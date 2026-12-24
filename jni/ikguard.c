/*
 * ikguard —— 本地管理页资源保护模块（5.5.157 起实现已并入 ikcrypto.c）。
 *
 * 这里原来放着：两份 32 字节常量（M/K）、nativeKey 密钥派生、nativeProbe 环境探测。
 * 5.5.157 把 AES-256-GCM 解密、gzip 解压、SHA-256 完整性校验也搬进 native 之后，
 * 这几块都在 ikcrypto.c 里统一维护（密钥派生与探测逻辑一字未改，常量值也没动）。
 *
 * 保留这个文件是为了让 build-ikguard.sh 的编译单元和设计说明还在原处；
 * 它本身不导出任何符号，也不产生任何 .text。
 */
