#!/bin/bash
# IK工具箱 5.5.9 构建脚本
# 需要 JDK 17、Android SDK、Gradle 9.x。资源白名单、签名、版本号都在 build.gradle.kts。
set -e
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-/home/user/.jdk17/jdk17}"
export ANDROID_HOME="${ANDROID_HOME:-/home/user/.android-sdk}"

GRADLE_BIN="${GRADLE_BIN:-/home/user/.gradle/wrapper/dists/gradle-9.3.1-all/9ot9r568e8zfvvd4mn8rbu1j0/gradle-9.3.1/bin/gradle}"
if [ ! -x "$GRADLE_BIN" ]; then
  GRADLE_BIN="$(command -v gradle || true)"
fi
[ -n "$GRADLE_BIN" ] || { echo "找不到 gradle，请设置 GRADLE_BIN"; exit 1; }

"$GRADLE_BIN" assembleRelease --offline
echo "APK: build/outputs/apk/release/ik50-release.apk"
