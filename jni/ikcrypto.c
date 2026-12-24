/*
 * ikcrypto —— 本地管理页的 native 解密层（5.5.157）。
 *
 * 为什么要把解密搬到 native：
 *   以前 AES-GCM 走 Java 的 Cipher Provider，frida 只要 hook 一次 Cipher.doFinal 就能直接拿到明文页面。
 *   现在整条链路在 so 里完成：解析 IKP4 分片 → 密钥派生 → AES-256-GCM 解密 → gzip 解压 → SHA-256 校验，
 *   Java 侧只拿到一个已经校验过的 byte[]，Java 层没有任何一处能直接产出明文。
 *
 * 完整性校验：
 *   解密出来的明文段算 SHA-256，与编译进 so 的常量比对；对不上直接返回 NULL。
 *   这样即使有人 hook 了 WebView 的加载入口想换成自己那份页面，也会在 native 侧先被判掉。
 *
 * 自带实现，不依赖外部 crypto 库：AES-256（查表 SBOX 运行时生成）、GCM（GHASH 软件乘法）、SHA-256。
 * gzip 解压用系统 zlib（Android 自带 libz）。
 */
#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <zlib.h>
#include <unistd.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/resource.h>

/*
 * 5.5.160：反内存 dump。
 *   1) 进程启动即 PR_SET_DUMPABLE=0：非 root 的 ptrace / coredump / /proc/pid/mem 抓取直接被内核拒掉。
 *   2) 明文缓冲改成 mmap 出来的页，MADV_DONTDUMP 标记 + mlock 尽量锁在内存（失败的忽略），
 *      用完 memset 0 再 munmap；这样 memdump 抓到的绝大多数页面里没有整段 HTML。
 * 注意：mlock 受 RLIMIT_MEMLOCK 限制，锁不上就当普通匿名页用，不影响功能。
 */
static void *sec_alloc(size_t n) {
    if (n == 0) n = 1;
    void *p = mmap(NULL, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (p == MAP_FAILED) return NULL;
#ifdef MADV_DONTDUMP
    (void) madvise(p, n, MADV_DONTDUMP);
#endif
    (void) mlock(p, n);
    return p;
}

static void sec_free(void *p, size_t n) {
    if (p == NULL) return;
    memset(p, 0, n);
    (void) munlock(p, n);
    munmap(p, n);
}

__attribute__((constructor)) static void harden_process(void) {
    (void) prctl(PR_SET_DUMPABLE, 0, 0, 0, 0);
}

/* ============================== AES-256 ============================== */

static unsigned char SBOX[256];
static int SBOX_READY = 0;

static unsigned char gmul(unsigned char a, unsigned char b) {
    unsigned char p = 0;
    for (int i = 0; i < 8; i++) {
        if (b & 1) p ^= a;
        unsigned char hi = (unsigned char) (a & 0x80);
        a = (unsigned char) (a << 1);
        if (hi) a ^= 0x1b;
        b = (unsigned char) (b >> 1);
    }
    return p;
}

static unsigned char rotl8(unsigned char x, int n) {
    return (unsigned char) ((x << n) | (x >> (8 - n)));
}

static void sbox_init(void) {
    if (SBOX_READY) return;
    unsigned char inv[256];
    inv[0] = 0;
    for (int i = 1; i < 256; i++) {
        inv[i] = 0;
        for (int j = 1; j < 256; j++) {
            if (gmul((unsigned char) i, (unsigned char) j) == 1) { inv[i] = (unsigned char) j; break; }
        }
    }
    for (int i = 0; i < 256; i++) {
        unsigned char x = inv[i];
        unsigned char s = (unsigned char) (x ^ rotl8(x, 1) ^ rotl8(x, 2) ^ rotl8(x, 3) ^ rotl8(x, 4) ^ 0x63);
        SBOX[i] = s;
    }
    SBOX_READY = 1;
}

static unsigned char xtime(unsigned char x) {
    return (unsigned char) ((x << 1) ^ ((x & 0x80) ? 0x1b : 0x00));
}

/* AES-256：Nk=8，Nr=14，轮密钥 240 字节 */
static void aes256_expand(const unsigned char key[32], unsigned char rk[240]) {
    unsigned char w[240];
    memcpy(w, key, 32);
    unsigned char rcon = 1;
    for (int i = 8; i < 60; i++) {
        unsigned char t0 = w[(i - 1) * 4 + 0];
        unsigned char t1 = w[(i - 1) * 4 + 1];
        unsigned char t2 = w[(i - 1) * 4 + 2];
        unsigned char t3 = w[(i - 1) * 4 + 3];
        if (i % 8 == 0) {
            unsigned char n0 = (unsigned char) (SBOX[t1] ^ rcon);
            unsigned char n1 = SBOX[t2];
            unsigned char n2 = SBOX[t3];
            unsigned char n3 = SBOX[t0];
            t0 = n0; t1 = n1; t2 = n2; t3 = n3;
            rcon = xtime(rcon);
        } else if (i % 8 == 4) {
            t0 = SBOX[t0]; t1 = SBOX[t1]; t2 = SBOX[t2]; t3 = SBOX[t3];
        }
        w[i * 4 + 0] = (unsigned char) (w[(i - 8) * 4 + 0] ^ t0);
        w[i * 4 + 1] = (unsigned char) (w[(i - 8) * 4 + 1] ^ t1);
        w[i * 4 + 2] = (unsigned char) (w[(i - 8) * 4 + 2] ^ t2);
        w[i * 4 + 3] = (unsigned char) (w[(i - 8) * 4 + 3] ^ t3);
    }
    memcpy(rk, w, 240);
}

/* 单块加密；state 按列主序：s[r + 4c] */
static void aes256_encrypt_block(const unsigned char rk[240], const unsigned char in[16], unsigned char out[16]) {
    unsigned char s[16];
    memcpy(s, in, 16);
    for (int i = 0; i < 16; i++) s[i] ^= rk[i];

    for (int round = 1; round <= 14; round++) {
        /* SubBytes */
        for (int i = 0; i < 16; i++) s[i] = SBOX[s[i]];
        /* ShiftRows */
        unsigned char t[16];
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                t[r + 4 * c] = s[r + 4 * ((c + r) & 3)];
            }
        }
        memcpy(s, t, 16);
        /* MixColumns（最后一轮不做） */
        if (round != 14) {
            for (int c = 0; c < 4; c++) {
                unsigned char a0 = s[4 * c + 0], a1 = s[4 * c + 1], a2 = s[4 * c + 2], a3 = s[4 * c + 3];
                unsigned char b0 = (unsigned char) (gmul(a0, 2) ^ gmul(a1, 3) ^ a2 ^ a3);
                unsigned char b1 = (unsigned char) (a0 ^ gmul(a1, 2) ^ gmul(a2, 3) ^ a3);
                unsigned char b2 = (unsigned char) (a0 ^ a1 ^ gmul(a2, 2) ^ gmul(a3, 3));
                unsigned char b3 = (unsigned char) (gmul(a0, 3) ^ a1 ^ a2 ^ gmul(a3, 2));
                s[4 * c + 0] = b0; s[4 * c + 1] = b1; s[4 * c + 2] = b2; s[4 * c + 3] = b3;
            }
        }
        /* AddRoundKey */
        for (int i = 0; i < 16; i++) s[i] ^= rk[round * 16 + i];
    }
    memcpy(out, s, 16);
}

/* ============================== GCM ============================== */

static void ghash_mul(unsigned char X[16], const unsigned char H[16]) {
    unsigned char Z[16];
    unsigned char V[16];
    memset(Z, 0, 16);
    memcpy(V, H, 16);
    for (int i = 0; i < 128; i++) {
        int bit = (X[i >> 3] >> (7 - (i & 7))) & 1;
        if (bit) for (int j = 0; j < 16; j++) Z[j] ^= V[j];
        int lsb = V[15] & 1;
        for (int j = 15; j > 0; j--) V[j] = (unsigned char) ((V[j] >> 1) | ((V[j - 1] & 1) << 7));
        V[0] = (unsigned char) (V[0] >> 1);
        if (lsb) V[0] ^= 0xe1;
    }
    memcpy(X, Z, 16);
}

static void ghash(const unsigned char H[16], const unsigned char *aad, size_t alen,
                  const unsigned char *ct, size_t clen, unsigned char out[16]) {
    unsigned char Y[16];
    unsigned char blk[16];
    memset(Y, 0, 16);
    size_t i = 0;
    while (i < alen) {
        size_t n = alen - i;
        if (n > 16) n = 16;
        memset(blk, 0, 16);
        memcpy(blk, aad + i, n);
        for (int j = 0; j < 16; j++) Y[j] ^= blk[j];
        ghash_mul(Y, H);
        i += n;
    }
    i = 0;
    while (i < clen) {
        size_t n = clen - i;
        if (n > 16) n = 16;
        memset(blk, 0, 16);
        memcpy(blk, ct + i, n);
        for (int j = 0; j < 16; j++) Y[j] ^= blk[j];
        ghash_mul(Y, H);
        i += n;
    }
    memset(blk, 0, 16);
    unsigned long long abits = (unsigned long long) alen * 8ULL;
    unsigned long long cbits = (unsigned long long) clen * 8ULL;
    for (int j = 0; j < 8; j++) {
        blk[7 - j] = (unsigned char) (abits >> (8 * j));
        blk[15 - j] = (unsigned char) (cbits >> (8 * j));
    }
    for (int j = 0; j < 16; j++) Y[j] ^= blk[j];
    ghash_mul(Y, H);
    memcpy(out, Y, 16);
}

/* 12 字节 IV 的 AES-256-GCM 解密；成功 0，认证失败 1 */
static int gcm_decrypt(const unsigned char key[32], const unsigned char iv[12],
                       const unsigned char *aad, size_t alen,
                       const unsigned char *ct, size_t clen,
                       unsigned char *out) {
    unsigned char rk[240];
    aes256_expand(key, rk);

    unsigned char H[16];
    unsigned char zero[16];
    memset(zero, 0, 16);
    aes256_encrypt_block(rk, zero, H);

    unsigned char J0[16];
    memcpy(J0, iv, 12);
    J0[12] = 0; J0[13] = 0; J0[14] = 0; J0[15] = 1;

    unsigned char ctr[16];
    memcpy(ctr, J0, 16);

    size_t off = 0;
    unsigned char ks[16];
    while (off < clen) {
        for (int j = 15; j >= 12; j--) {
            if (++ctr[j] != 0) break;
        }
        aes256_encrypt_block(rk, ctr, ks);
        size_t n = clen - off;
        if (n > 16) n = 16;
        for (size_t j = 0; j < n; j++) out[off + j] = (unsigned char) (ct[off + j] ^ ks[j]);
        off += n;
    }

    unsigned char S[16];
    aes256_encrypt_block(rk, J0, S);
    unsigned char g[16];
    ghash(H, aad, alen, ct, clen, g);
    unsigned char tag[16];
    for (int i = 0; i < 16; i++) tag[i] = (unsigned char) (S[i] ^ g[i]);

    int diff = 0;
    for (int i = 0; i < 16; i++) diff |= (tag[i] ^ ct[clen + i]);
    memset(rk, 0, sizeof rk);
    memset(H, 0, 16);
    return diff == 0 ? 0 : 1;
}

/* ============================== SHA-256 ============================== */

static const unsigned int K256[64] = {
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
};

static unsigned int ror32(unsigned int x, int n) { return (x >> n) | (x << (32 - n)); }

static void sha256(const unsigned char *data, size_t len, unsigned char out[32]) {
    unsigned int h[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
                         0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
    size_t total = len;
    size_t blocks = (len + 8) / 64 + 1;
    unsigned char *buf = (unsigned char *) calloc(blocks * 64, 1);
    if (buf == NULL) { memset(out, 0, 32); return; }
    memcpy(buf, data, len);
    buf[len] = 0x80;
    unsigned long long bits = (unsigned long long) total * 8ULL;
    for (int i = 0; i < 8; i++) buf[blocks * 64 - 1 - i] = (unsigned char) (bits >> (8 * i));

    for (size_t b = 0; b < blocks; b++) {
        unsigned int w[64];
        for (int i = 0; i < 16; i++) {
            const unsigned char *p = buf + b * 64 + i * 4;
            w[i] = ((unsigned int) p[0] << 24) | ((unsigned int) p[1] << 16) | ((unsigned int) p[2] << 8) | p[3];
        }
        for (int i = 16; i < 64; i++) {
            unsigned int s0 = ror32(w[i - 15], 7) ^ ror32(w[i - 15], 18) ^ (w[i - 15] >> 3);
            unsigned int s1 = ror32(w[i - 2], 17) ^ ror32(w[i - 2], 19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16] + s0 + w[i - 7] + s1;
        }
        unsigned int a = h[0], bb = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7];
        for (int i = 0; i < 64; i++) {
            unsigned int S1 = ror32(e, 6) ^ ror32(e, 11) ^ ror32(e, 25);
            unsigned int ch = (e & f) ^ ((~e) & g);
            unsigned int t1 = hh + S1 + ch + K256[i] + w[i];
            unsigned int S0 = ror32(a, 2) ^ ror32(a, 13) ^ ror32(a, 22);
            unsigned int mj = (a & bb) ^ (a & c) ^ (bb & c);
            unsigned int t2 = S0 + mj;
            hh = g; g = f; f = e; e = d + t1; d = c; c = bb; bb = a; a = t1 + t2;
        }
        h[0] += a; h[1] += bb; h[2] += c; h[3] += d;
        h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
    }
    free(buf);
    for (int i = 0; i < 8; i++) {
        out[i * 4 + 0] = (unsigned char) (h[i] >> 24);
        out[i * 4 + 1] = (unsigned char) (h[i] >> 16);
        out[i * 4 + 2] = (unsigned char) (h[i] >> 8);
        out[i * 4 + 3] = (unsigned char) (h[i]);
    }
}

/* ============================== gzip ============================== */

static unsigned char *gunzip(const unsigned char *in, size_t inLen, size_t *outLen) {
    if (inLen < 18) return NULL;
    if (in[0] != 0x1f || in[1] != 0x8b) return NULL;
    z_stream zs;
    memset(&zs, 0, sizeof zs);
    if (inflateInit2(&zs, 16 + MAX_WBITS) != Z_OK) return NULL;

    size_t cap = inLen * 6 + 8192;
    if (cap > (size_t) 4 * 1024 * 1024) cap = (size_t) 4 * 1024 * 1024;
    unsigned char *out = (unsigned char *) malloc(cap);
    if (out == NULL) { inflateEnd(&zs); return NULL; }

    zs.next_in = (Bytef *) in;
    zs.avail_in = (uInt) inLen;

    size_t produced = 0;
    for (;;) {
        zs.next_out = out + produced;
        zs.avail_out = (uInt) (cap - produced);
        int rc = inflate(&zs, Z_NO_FLUSH);
        produced = (size_t) zs.total_out;
        if (rc == Z_STREAM_END) {
            inflateEnd(&zs);
            *outLen = produced;
            return out;
        }
        if (rc != Z_OK) {
            memset(out, 0, produced);
            free(out);
            inflateEnd(&zs);
            return NULL;
        }
        if (zs.avail_out == 0) {
            size_t ncap = cap * 2;
            if (ncap > (size_t) 32 * 1024 * 1024) {
                memset(out, 0, produced);
                free(out);
                inflateEnd(&zs);
                return NULL;
            }
            unsigned char *bigger = (unsigned char *) realloc(out, ncap);
            if (bigger == NULL) {
                memset(out, 0, produced);
                free(out);
                inflateEnd(&zs);
                return NULL;
            }
            out = bigger;
            cap = ncap;
        } else if (zs.avail_in == 0) {
            /* 输入吃完还没结束：数据被截断 */
            memset(out, 0, produced);
            free(out);
            inflateEnd(&zs);
            return NULL;
        }
    }
}

/* ============================== 密钥 + 分片解封 ============================== */

/* 32 字节被切成 4 段 × 8 字节，分散声明，运行时按 0..3 顺序拼回。 */
__attribute__((used)) static const unsigned char M0[8] = {0xf8, 0x7d, 0xb6, 0x86, 0xbd, 0x0c, 0xbf, 0x79};
__attribute__((used)) static const unsigned char M1[8] = {0x3e, 0x8c, 0xdc, 0x94, 0xc9, 0xe0, 0x5f, 0x82};
__attribute__((used)) static const unsigned char M2[8] = {0xca, 0x29, 0x8c, 0xc1, 0xcb, 0x1c, 0x72, 0x78};
__attribute__((used)) static const unsigned char M3[8] = {0x3b, 0x3e, 0x21, 0x83, 0xc5, 0x6d, 0x1b, 0x05};

__attribute__((used)) static const unsigned char K0[8] = {0x81, 0xbc, 0x1b, 0xda, 0xc5, 0x28, 0xc5, 0x67};
__attribute__((used)) static const unsigned char K1[8] = {0xcc, 0xc9, 0xf0, 0x75, 0xd7, 0x3b, 0xe0, 0xbd};
__attribute__((used)) static const unsigned char K2[8] = {0x14, 0x79, 0x35, 0x6d, 0xc5, 0x67, 0x4a, 0x81};
__attribute__((used)) static const unsigned char K3[8] = {0x7e, 0x3e, 0xe2, 0x6b, 0xe1, 0x7a, 0xc5, 0x5c};

/* 两段明文的 SHA-256，编译进 so；页面源码一改必须同步重算，否则拒绝加载。 */
__attribute__((used)) static const unsigned char H0[32] = {0x75,0x31,0x6b,0xb6,0xb1,0x7e,0xc5,0x4f,0xdf,0xa9,0x9a,0x2e,0xa3,0x6e,0x50,0x6f,0xce,0x2b,0x60,0x4a,0xa6,0xd2,0xfd,0xd3,0x95,0xaa,0xb3,0x72,0x73,0xe7,0xad,0xb7};
__attribute__((used)) static const unsigned char H1[32] = {0x5c,0xfe,0xc1,0x8e,0xd6,0x4c,0x8a,0x7c,0xc1,0x01,0x89,0x98,0x36,0xce,0xef,0xff,0x16,0x50,0x95,0x15,0xff,0x31,0xde,0x47,0xe8,0x81,0xd2,0xe3,0xed,0xbe,0x44,0x4f};

static int ERR = 0;

static void derive_key(const unsigned char *sig, int sl, unsigned char out[32]) {
    volatile const unsigned char *ms[4];
    volatile const unsigned char *ks[4];
    ms[0] = M0; ms[1] = M1; ms[2] = M2; ms[3] = M3;
    ks[0] = K0; ks[1] = K1; ks[2] = K2; ks[3] = K3;
    for (int seg = 0; seg < 4; seg++) {
        for (int j = 0; j < 8; j++) {
            int i = seg * 8 + j;
            out[i] = (unsigned char) (ms[seg][j] ^ ks[seg][j] ^ sig[i % sl]);
        }
    }
}

static void fill_const_hashes(void) {
    /* 让编译器不要把两段 hash 折成一段可识别的模式；实际比较走 volatile 指针 */
}

/* 5.5.158：nativeKey 这个导出已删——Java 侧早就不走它了，留着只是多一个可被 hook 的入口。
 * 密钥派生改由 derive_key() 在 nativeStage 内部完成，外部无法单独调用。 */

/* ===== 5.5.161：审计链的 MAC 放进 native =====
 * 之前审计链是 Java 里算 SHA-256，任何人写个脚本就能把整条链重算一遍，删记录也看不出。
 * 现在每条记录的 h = HMAC-SHA256(Key, t|w|prev)，Key = SHA-256("IKAUDIT|" || 签名SHA-1 || M常量)，
 * 只在 so 里算得出来；要伪造必须先把 so 里的 M 和这套派生逆出来。
 */
static void hmac_sha256(const unsigned char *key, size_t kl,
                        const unsigned char *msg, size_t ml, unsigned char out[32]) {
    unsigned char k[64];
    memset(k, 0, sizeof k);
    if (kl > 64) sha256(key, kl, k);
    else memcpy(k, key, kl);
    unsigned char ipad[64], opad[64];
    for (int i = 0; i < 64; i++) { ipad[i] = (unsigned char) (k[i] ^ 0x36); opad[i] = (unsigned char) (k[i] ^ 0x5c); }
    unsigned char *inner = (unsigned char *) malloc(64 + ml);
    if (inner == NULL) { memset(out, 0, 32); return; }
    memcpy(inner, ipad, 64);
    if (ml) memcpy(inner + 64, msg, ml);
    unsigned char ih[32];
    sha256(inner, 64 + ml, ih);
    memset(inner, 0, 64 + ml);
    free(inner);
    unsigned char outer[96];
    memcpy(outer, opad, 64);
    memcpy(outer + 64, ih, 32);
    sha256(outer, 96, out);
    memset(k, 0, sizeof k); memset(ipad, 0, 64); memset(opad, 0, 64); memset(outer, 0, 96);
}

static void audit_key(const unsigned char *sig, int sl, unsigned char out[32]) {
    volatile const unsigned char *ms[4];
    ms[0] = M0; ms[1] = M1; ms[2] = M2; ms[3] = M3;
    unsigned char buf[16 + 20 + 32 + 4];
    int n = 0;
    const char *tag = "IKAUDIT|v2|";
    int tl = 11;
    memcpy(buf, tag, (size_t) tl); n = tl;
    int c = sl > 20 ? 20 : sl;
    memcpy(buf + n, sig, (size_t) c); n += c;
    for (int seg = 0; seg < 4; seg++) { memcpy(buf + n, (const void *) ms[seg], 8); n += 8; }
    memcpy(buf + n, "|end", 4); n += 4;
    sha256(buf, (size_t) n, out);
    memset(buf, 0, sizeof buf);
}

JNIEXPORT jstring JNICALL
Java_com_roomarchive_server_PanelLoader_nativeAuditMac(JNIEnv *env, jclass clz,
                                                       jstring prevS, jstring tS,
                                                       jstring wS, jbyteArray sigArr) {
    (void) clz;
    if (prevS == NULL || tS == NULL || wS == NULL || sigArr == NULL) return NULL;
    jsize sl = (*env)->GetArrayLength(env, sigArr);
    if (sl <= 0) return NULL;
    unsigned char sig[20];
    if (sl > 20) sl = 20;
    (*env)->GetByteArrayRegion(env, sigArr, 0, sl, (jbyte *) sig);

    const char *prev = (*env)->GetStringUTFChars(env, prevS, NULL);
    const char *tt = (*env)->GetStringUTFChars(env, tS, NULL);
    const char *ww = (*env)->GetStringUTFChars(env, wS, NULL);
    if (prev == NULL || tt == NULL || ww == NULL) {
        if (prev) (*env)->ReleaseStringUTFChars(env, prevS, prev);
        if (tt) (*env)->ReleaseStringUTFChars(env, tS, tt);
        if (ww) (*env)->ReleaseStringUTFChars(env, wS, ww);
        return NULL;
    }
    size_t pl = strlen(prev), tlen = strlen(tt), wlen = strlen(ww);
    size_t ml = pl + tlen + wlen + 2;
    unsigned char *msg = (unsigned char *) sec_alloc(ml);
    if (msg == NULL) msg = (unsigned char *) malloc(ml);
    if (msg == NULL) {
        (*env)->ReleaseStringUTFChars(env, prevS, prev);
        (*env)->ReleaseStringUTFChars(env, tS, tt);
        (*env)->ReleaseStringUTFChars(env, wS, ww);
        return NULL;
    }
    memcpy(msg, tt, tlen); msg[tlen] = '|';
    memcpy(msg + tlen + 1, ww, wlen); msg[tlen + 1 + wlen] = '|';
    memcpy(msg + tlen + wlen + 2, prev, pl);

    unsigned char key[32], mac[32];
    audit_key(sig, (int) sl, key);
    hmac_sha256(key, 32, msg, ml, mac);
    memset(key, 0, 32);
    memset(msg, 0, ml);
    free(msg);
    (*env)->ReleaseStringUTFChars(env, prevS, prev);
    (*env)->ReleaseStringUTFChars(env, tS, tt);
    (*env)->ReleaseStringUTFChars(env, wS, ww);

    static const char *hexd = "0123456789abcdef";
    char hex[65];
    for (int i = 0; i < 32; i++) { hex[i * 2] = hexd[(mac[i] >> 4) & 0xf]; hex[i * 2 + 1] = hexd[mac[i] & 0xf]; }
    hex[64] = 0;
    return (*env)->NewStringUTF(env, hex);
}

JNIEXPORT jint JNICALL
Java_com_roomarchive_server_PanelLoader_nativeErr(JNIEnv *env, jclass clz) {
    (void) env; (void) clz;
    return (jint) ERR;
}

/*
 * 解封第 idx 段：blob = assets/ik_panel.bin 全文，sig = 签名 SHA-1，aad = Java 侧拼好的 AAD 串。
 * 成功返回解压后的明文（jbyteArray），失败返回 NULL，错误码见 nativeErr：
 *   1 格式不对 / 2 找不到该段 / 3 GCM 认证失败 / 4 完整性校验不通过 / 5 解压失败
 */
JNIEXPORT jbyteArray JNICALL
Java_com_roomarchive_server_PanelLoader_nativeStage(JNIEnv *env, jclass clz,
                                                    jint idx, jbyteArray blobArr,
                                                    jbyteArray sigArr, jbyteArray aadArr) {
    (void) clz;
    ERR = 0;
    if (blobArr == NULL || sigArr == NULL) { ERR = 1; return NULL; }
    sbox_init();

    jsize bl = (*env)->GetArrayLength(env, blobArr);
    if (bl < 16) { ERR = 1; return NULL; }
    unsigned char *blob = (unsigned char *) malloc((size_t) bl);
    if (blob == NULL) { ERR = 1; return NULL; }
    (*env)->GetByteArrayRegion(env, blobArr, 0, bl, (jbyte *) blob);

    if (!(blob[0] == 'I' && blob[1] == 'K' && blob[2] == 'P' && blob[3] == '4') || blob[4] != 4) {
        ERR = 1; free(blob); return NULL;
    }
    int count = blob[6] & 0xff;
    if (idx < 0 || idx >= count) { ERR = 2; free(blob); return NULL; }

    /* 定位段表：头部 8 字节之后是 count × (len4 + iv12 + ct) */
    size_t pos = 8;
    const unsigned char *segIv = NULL;
    const unsigned char *segCt = NULL;
    size_t segCtLen = 0;
    for (int i = 0; i < count; i++) {
        if (pos + 4 > (size_t) bl) { ERR = 1; free(blob); return NULL; }
        size_t segLen = ((size_t) blob[pos] << 24) | ((size_t) blob[pos + 1] << 16)
                        | ((size_t) blob[pos + 2] << 8) | (size_t) blob[pos + 3];
        pos += 4;
        if (segLen < 28 || pos + 12 + segLen > (size_t) bl) { ERR = 1; free(blob); return NULL; }
        if (i == idx) {
            segIv = blob + pos;
            segCt = blob + pos + 12;
            segCtLen = segLen; /* 含 16 字节 tag */
        }
        pos += 12 + segLen;
    }
    if (segIv == NULL || segCtLen < 16) { ERR = 2; free(blob); return NULL; }

    unsigned char sig[64];
    memset(sig, 0, sizeof sig);
    jsize sl = (*env)->GetArrayLength(env, sigArr);
    if (sl <= 0) { ERR = 1; free(blob); return NULL; }
    if (sl > 64) sl = 64;
    (*env)->GetByteArrayRegion(env, sigArr, 0, sl, (jbyte *) sig);

    unsigned char key[32];
    derive_key(sig, (int) sl, key);

    unsigned char *aad = NULL;
    size_t aadLen = 0;
    if (aadArr != NULL) {
        jsize al = (*env)->GetArrayLength(env, aadArr);
        if (al > 0) {
            aad = (unsigned char *) malloc((size_t) al);
            if (aad != NULL) {
                (*env)->GetByteArrayRegion(env, aadArr, 0, al, (jbyte *) aad);
                aadLen = (size_t) al;
            }
        }
    }

    size_t dataLen = segCtLen - 16;
    unsigned char *plain = (unsigned char *) malloc(dataLen == 0 ? 1 : dataLen);
    if (plain == NULL) {
        free(blob); if (aad) free(aad); memset(key, 0, 32); ERR = 1; return NULL;
    }

    int rc = gcm_decrypt(key, segIv, aad, aadLen, segCt, dataLen, plain);
    memset(key, 0, 32);
    memset(sig, 0, sizeof sig);
    if (aad) { memset(aad, 0, aadLen); free(aad); }
    free(blob);
    if (rc != 0) {
        sec_free(plain, (size_t) dataLen);
        ERR = 3;
        return NULL;
    }

    size_t outLen = 0;
    unsigned char *body = gunzip(plain, dataLen, &outLen);
    sec_free(plain, (size_t) dataLen);
    if (body == NULL) { ERR = 5; return NULL; }
    /* gunzip 出来的 body 也挪到不可 dump 的页上 */
    int bodySec = 0;
    unsigned char *safe = (unsigned char *) sec_alloc(outLen ? outLen : 1);
    if (safe != NULL) {
        memcpy(safe, body, outLen);
        memset(body, 0, outLen);
        free(body);
        body = safe;
        bodySec = 1;
    }
#define BODY_RELEASE() do { if (bodySec) sec_free(body, outLen); \
        else { memset(body, 0, outLen); free(body); } } while (0)

    /* 完整性校验：与编译进 so 的常量比对 */
    unsigned char h[32];
    sha256(body, outLen, h);
    volatile const unsigned char *want = (idx == 0) ? H0 : H1;
    int diff = 0;
    for (int i = 0; i < 32; i++) diff |= (h[i] ^ want[i]);
    if (diff != 0) {
        BODY_RELEASE();
        ERR = 4;
        return NULL;
    }

    jbyteArray out = (*env)->NewByteArray(env, (jsize) outLen);
    if (out == NULL) {
        BODY_RELEASE();
        ERR = 1;
        return NULL;
    }
    (*env)->SetByteArrayRegion(env, out, 0, (jsize) outLen, (jbyte *) body);
    BODY_RELEASE();
#undef BODY_RELEASE
    return out;
}

/* ============================== 环境探测 ============================== */

static int scan_proc(const char *path, const char *const *needles, int n) {
    FILE *f = fopen(path, "r");
    if (f == NULL) return 0;
    char line[512];
    int hit = 0;
    int lines = 0;
    while (!hit && lines < 4000 && fgets(line, sizeof line, f) != NULL) {
        lines++;
        for (int i = 0; i < n; i++) {
            if (needles[i] != NULL && strstr(line, needles[i]) != NULL) { hit = 1; break; }
        }
    }
    fclose(f);
    return hit;
}

static int tracer_pid(void) {
    FILE *f = fopen("/proc/self/status", "r");
    if (f == NULL) return 0;
    char line[256];
    int pid = 0;
    while (fgets(line, sizeof line, f) != NULL) {
        if (strncmp(line, "TracerPid:", 10) == 0) {
            pid = atoi(line + 10);
            break;
        }
    }
    fclose(f);
    return pid;
}

JNIEXPORT jint JNICALL
Java_com_roomarchive_server_PanelLoader_nativeProbe(JNIEnv *env, jclass clz) {
    (void) env; (void) clz;
    int bits = 0;
    if (tracer_pid() > 0) bits |= 1;

    static const char *const dyn[] = {"frida", "gum-js-loop", "gum-init", "linjector"};
    if (scan_proc("/proc/self/maps", dyn, 4)) bits |= 2;

    /* 5.5.162：原来只匹配 "gadget"，有些厂商的库名里也带这个词，会误判成 frida。
     * 收紧成 frida 自己的几个固定文件名。 */
    static const char *const gad[] = {"frida-gadget", "libgadget.so", "gadget.so", "libfrida"};
    if (scan_proc("/proc/self/maps", gad, 4)) bits |= 4;

    static const char *const dbg[] = {"gdb", "lldb", "libdbg", "ida-server", "android_server"};
    if (scan_proc("/proc/self/maps", dbg, 5)) bits |= 8;

    static const char *const xp[] = {"xposed", "lsposed", "edxposed", "zygisk"};
    if (scan_proc("/proc/self/maps", xp, 4)) bits |= 16;

    return (jint) bits;
}
