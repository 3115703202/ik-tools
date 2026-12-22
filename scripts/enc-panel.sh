#!/bin/sh
# 重新加密本地管理页（开发者后台）
#   明文源：<工程上级>/.priv/panel/admin.html   （不进 git）
#   密钥：  <工程上级>/.priv/panel/panel.key    （不进 git，勿丢，丢了旧密文就解不开）
#   产物：  assets/ik_panel.bin                 （进 git / 进 APK）
# 用法：sh scripts/enc-panel.sh
set -e

ROOT=$(cd "$(dirname "$0")/.." && pwd)
PRIV=$(cd "$ROOT/.." && pwd)/.priv/panel
JAVA=/home/user/.jdk17/jdk17/bin/java
JAVAC=/home/user/.jdk17/jdk17/bin/javac

[ -f "$PRIV/admin.html" ] || { echo "找不到明文源 $PRIV/admin.html"; exit 1; }
[ -f "$PRIV/panel.key" ]  || { echo "找不到密钥 $PRIV/panel.key"; exit 1; }

KEY=$(od -An -tx1 -v "$PRIV/panel.key" | tr -d ' \n')
[ ${#KEY} -eq 64 ] || { echo "密钥长度不是 32 字节"; exit 1; }

rm -rf /tmp/penc-tool && mkdir -p /tmp/penc-tool
"$JAVAC" -d /tmp/penc-tool "$ROOT/tools/PanelEnc.java"
"$JAVA" -cp /tmp/penc-tool PanelEnc "$KEY" "$PRIV/admin.html" "$ROOT/assets/ik_panel.bin"
echo "完成：$ROOT/assets/ik_panel.bin"
