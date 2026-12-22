/*
 * ikguard —— 本地管理页资源的密钥派生模块。
 *
 * 设计要点：
 * 1) 32 字节资源密钥不以任何形式整体出现在 Java / assets 里；
 *    so 中只保存两份互相异或后才有意义的常量，且与「本机 APK 签名证书 SHA-1」再做一次循环异或，
 *    所以重签名后的包拿到的密钥是错的，AES-GCM 认证会直接失败。
 * 2) 读取常量时走 volatile 指针，避免编译器把两份常量折叠成一份，静态搜索更难命中。
 * 3) 导出函数只做密钥回填，真正的解密在 Java 侧完成（GCM 由平台 Provider 提供，无需自带实现）。
 */
#include <jni.h>
#include <string.h>

__attribute__((used)) static const unsigned char IK_M[32] = {
0xf8, 0x7d, 0xb6, 0x86, 0xbd, 0x0c, 0xbf, 0x79,
0x3e, 0x8c, 0xdc, 0x94, 0xc9, 0xe0, 0x5f, 0x82,
0xca, 0x29, 0x8c, 0xc1, 0xcb, 0x1c, 0x72, 0x78,
0x3b, 0x3e, 0x21, 0x83, 0xc5, 0x6d, 0x1b, 0x05
};

__attribute__((used)) static const unsigned char IK_K[32] = {
0x81, 0xbc, 0x1b, 0xda, 0xc5, 0x28, 0xc5, 0x67,
0xcc, 0xc9, 0xf0, 0x75, 0xd7, 0x3b, 0xe0, 0xbd,
0x14, 0x79, 0x35, 0x6d, 0xc5, 0x67, 0x4a, 0x81,
0x7e, 0x3e, 0xe2, 0x6b, 0xe1, 0x7a, 0xc5, 0x5c
};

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

    volatile const unsigned char *m = IK_M;
    volatile const unsigned char *k = IK_K;
    unsigned char out[32];
    for (int i = 0; i < 32; i++) {
        out[i] = (unsigned char) (m[i] ^ k[i] ^ sig[i % sl]);
    }
    (*env)->SetByteArrayRegion(env, outArr, 0, 32, (jbyte *) out);

    memset(out, 0, sizeof out);
    memset(sig, 0, sizeof sig);
}
