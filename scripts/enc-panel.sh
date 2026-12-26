#!/bin/sh
# 重新加密本地管理页（开发者后台）
#   5.6.4 起改由 scripts/pack-panel.py 打包（IKP4 两段密文 + 页面内双语字典）：
#     明文源：<工程上级>/.priv/panel/stage0.html（登录页）、stage1.html（数据页）
#     英文字典：<工程上级>/.priv/panel/xdict.json
#     产物：assets/ik_panel.bin   —— 打完会打印新的 H0/H1，必须粘回 PanelLoader.java
# 旧的 tools/PanelEnc.java（IKP1 单段格式）已不再使用，native 只认 IKP4。
# 用法：sh scripts/enc-panel.sh
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
python3 "$ROOT/scripts/pack-panel.py"
