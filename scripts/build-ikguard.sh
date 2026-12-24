#!/bin/sh
# 编译 libikguard.so（本地管理页密钥派生模块）
# 用法：sh scripts/build-ikguard.sh
set -e

ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK_BIN=/home/user/.android-sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin
API=24

mkdir -p "$ROOT/libs/ikguard/arm64-v8a" "$ROOT/libs/ikguard/armeabi-v7a"

"$NDK_BIN/aarch64-linux-android${API}-clang" -shared -O2 -fPIC -fvisibility=hidden \
  -Wl,--gc-sections -Wl,-z,relro -Wl,-z,now \
  -o "$ROOT/libs/ikguard/arm64-v8a/libikguard.so" "$ROOT/jni/ikguard.c" "$ROOT/jni/ikcrypto.c" -lz

"$NDK_BIN/armv7a-linux-androideabi${API}-clang" -shared -O2 -fPIC -fvisibility=hidden \
  -Wl,--gc-sections -Wl,-z,relro -Wl,-z,now \
  -o "$ROOT/libs/ikguard/armeabi-v7a/libikguard.so" "$ROOT/jni/ikguard.c" "$ROOT/jni/ikcrypto.c" -lz

ls -l "$ROOT/libs/ikguard/arm64-v8a/libikguard.so" "$ROOT/libs/ikguard/armeabi-v7a/libikguard.so"
