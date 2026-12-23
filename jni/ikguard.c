/*
 * ikguard —— 本地管理页资源的密钥派生与环境探测模块。
 *
 * 设计要点：
 * 1) 32 字节资源密钥不以任何形式整体出现在 Java / assets 里；
 *    so 中只保存两份互相异或后才有意义的常量，且与「本机 APK 签名证书 SHA-1」再做一次循环异或，
 *    所以重签名后的包拿到的密钥是错的，AES-GCM 认证会直接失败。
 * 2) 常量拆成 4 段 × 8 字节分开声明，运行时按顺序拼回；读取走 volatile 指针，
 *    避免编译器把两份常量折叠成一份，静态特征要同时命中八处才算还原。
 * 3) 派生算法本身保持不变——换算法等于换密钥，已有密文就解不开了。
 * 4) 导出函数只做密钥回填，真正的解密在 Java 侧完成（GCM 由平台 Provider 提供）。
 * 5) nativeProbe 做运行环境探测：被 ptrace、挂了 frida/gadget、连着 gdb/lldb 上报，
 *    Xposed / LSPosed 单独一位，只上报不拦——玩机用户自己就装，拦了等于把用户锁在门外。
 */
#include <jni.h>
#include <string.h>
#include <stdio.h>
#include <stdlib.h>

/* 32 字节被切成 4 段 × 8 字节，分散声明，运行时按 0..3 顺序拼回。 */
__attribute__((used)) static const unsigned char M0[8] = {0xf8, 0x7d, 0xb6, 0x86, 0xbd, 0x0c, 0xbf, 0x79};
__attribute__((used)) static const unsigned char M1[8] = {0x3e, 0x8c, 0xdc, 0x94, 0xc9, 0xe0, 0x5f, 0x82};
__attribute__((used)) static const unsigned char M2[8] = {0xca, 0x29, 0x8c, 0xc1, 0xcb, 0x1c, 0x72, 0x78};
__attribute__((used)) static const unsigned char M3[8] = {0x3b, 0x3e, 0x21, 0x83, 0xc5, 0x6d, 0x1b, 0x05};

__attribute__((used)) static const unsigned char K0[8] = {0x81, 0xbc, 0x1b, 0xda, 0xc5, 0x28, 0xc5, 0x67};
__attribute__((used)) static const unsigned char K1[8] = {0xcc, 0xc9, 0xf0, 0x75, 0xd7, 0x3b, 0xe0, 0xbd};
__attribute__((used)) static const unsigned char K2[8] = {0x14, 0x79, 0x35, 0x6d, 0xc5, 0x67, 0x4a, 0x81};
__attribute__((used)) static const unsigned char K3[8] = {0x7e, 0x3e, 0xe2, 0x6b, 0xe1, 0x7a, 0xc5, 0x5c};

JNIEXPORT void JNICALL
Java_com_roomarchive_server_PanelLoader_nativeKey(JNIEnv *env, jclass clz,
                                                  jbyteArray sigArr, jbyteArray outArr) {
    (void) clz;
    if (sigArr == NULL || outArr == NULL) return;
    jsize sl = (*env)->GetArrayLength(env, sigArr);
    jsize ol = (*env)->GetArrayLength(env, outArr);
    if (sl <= 0 || ol < 32) return;
    if (sl > 64) sl = 64;

    unsigned char sig[64];
    memset(sig, 0, sizeof sig);
    (*env)->GetByteArrayRegion(env, sigArr, 0, sl, (jbyte *) sig);

    volatile const unsigned char *ms[4];
    volatile const unsigned char *ks[4];
    ms[0] = M0; ms[1] = M1; ms[2] = M2; ms[3] = M3;
    ks[0] = K0; ks[1] = K1; ks[2] = K2; ks[3] = K3;

    unsigned char out[32];
    for (int seg = 0; seg < 4; seg++) {
        for (int j = 0; j < 8; j++) {
            int i = seg * 8 + j;
            out[i] = (unsigned char) (ms[seg][j] ^ ks[seg][j] ^ sig[i % sl]);
        }
    }
    (*env)->SetByteArrayRegion(env, outArr, 0, 32, (jbyte *) out);

    memset(out, 0, sizeof out);
    memset(sig, 0, sizeof sig);
}

/* 扫 /proc/self/<file>，出现任一 needle 即命中。 */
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

/* 读 TracerPid：非 0 表示有进程在 ptrace 我们。 */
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

    static const char *const gad[] = {"gadget", "libfrida", "frida-agent"};
    if (scan_proc("/proc/self/maps", gad, 3)) bits |= 4;

    static const char *const dbg[] = {"gdb", "lldb", "libdbg", "ida-server", "android_server"};
    if (scan_proc("/proc/self/maps", dbg, 5)) bits |= 8;

    /* 只上报，不参与锁定 */
    static const char *const xp[] = {"xposed", "lsposed", "edxposed", "zygisk"};
    if (scan_proc("/proc/self/maps", xp, 4)) bits |= 16;

    return (jint) bits;
}
