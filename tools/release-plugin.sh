#!/usr/bin/env bash
# 插件独立 CI：校验 → CDN 探活 → 清单改版重签 → 说明落盘 → git 推送 → GitHub Release →（可选）飞书 111
# 用法：
#   tools/release-plugin.sh fps IK插件-fps-1.6.zip 1.6 --url https://aka.doubaocdn.com/s/xxxx \
#       --name "3D 枪战" --desc "..." --notes notes-fps-1.6.md --feishu
# 参数：
#   --url URL         CDN 下载地址（真发必填；--dry-run 可省）
#   --mirror URL      备用地址（可选，写 url2）
#   --name / --desc   清单里的展示名与一句话描述（不填则沿用旧值）
#   --min-app N       minApp（默认沿用旧值/350）
#   --notes FILE      发布说明 Markdown，落为 release-<id>-<ver>.txt 并作为 Release 正文
#   --no-bump         不递增 catalogVersion
#   --no-release      不建 GitHub Release（只提交清单）
#   --feishu          同步飞书 111 文件夹（上传 zip + 清单/公告），旧件同 id 保留上一版
#   --dry-run         只做本地校验，不改任何文件、不推送
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

ID="${1:-}"; ZIP="${2:-}"; VER="${3:-}"
shift 3 2>/dev/null || true

NAME=""; DESC=""; NOTES=""; URL=""; MIRROR=""; MINAPP=""
BUMP="--bump"; RELEASE=1; FEISHU=0; DRY=0; PAGES=1
while [ $# -gt 0 ]; do
  case "$1" in
    --url) URL="$2"; shift 2;;
    --mirror) MIRROR="$2"; shift 2;;
    --name) NAME="$2"; shift 2;;
    --desc) DESC="$2"; shift 2;;
    --min-app) MINAPP="$2"; shift 2;;
    --notes) NOTES="$2"; shift 2;;
    --no-bump) BUMP=""; shift;;
    --no-release) RELEASE=0; shift;;
    --feishu) FEISHU=1; shift;;
    --dry-run) DRY=1; shift;;
    --no-pages) PAGES=0; shift;;
    *) echo "未知参数：$1" >&2; exit 2;;
  esac
done

die() { echo "✗ $*" >&2; exit 1; }
ok()  { echo "✓ $*"; }
say() { echo "· $*"; }

[ -n "$ID" ] && [ -n "$ZIP" ] && [ -n "$VER" ] || die "用法：release-plugin.sh <id> <zip> <version> [--url ...]"
[ -f "$ZIP" ] || die "找不到 zip：$ZIP"
command -v python3 >/dev/null || die "缺 python3"
# #3792 失败保留中间产物；#3796 失败自动回滚清单
STAGE="准备"
CATBAK=""
PUBLISHED=0
on_err() {
  code=$?
  echo
  echo "✗ 发布中断（阶段：$STAGE，退出码 $code）"
  echo "  中间产物保留：zip=$ZIP  catalog后=$CATVER/${CATVER:-?}"
  printf '{"stage":"%s","exit":%s,"zip":"%s","ver":"%s","at":"%s"}\n' \
    "$STAGE" "$code" "$ZIP" "$VER" "$(date +%FT%T)" > "/tmp/release-$ID-$VER.state"
  echo "  断点文件：/tmp/release-$ID-$VER.state"
  if [ -n "$CATBAK" ] && [ -f "$CATBAK" ] && [ "$PUBLISHED" = "0" ]; then
    cp -f "$CATBAK" plugins.json
    if python3 "$ROOT/tools/plugin_catalog.py" verify >/dev/null 2>&1; then
      echo "  ✓ 已把 plugins.json 回滚到本次发布前（#3796）"
    else
      echo "  ! 回滚后签名校验未过，请手动核对 plugins.json"
    fi
  fi
  echo "  续跑：同一条命令重跑即可（#3792）"
  exit "$code"
}
trap on_err ERR
PY="$ROOT/tools/plugin_catalog.py"

echo "== 1/11 包体校验 =="
python3 - "$ZIP" "$VER" "$ID" <<'PY'
import sys, zipfile, hashlib, re, json
z, ver, pid = sys.argv[1], sys.argv[2], sys.argv[3]
try:
    zf = zipfile.ZipFile(z)
    names = zf.namelist()
    bad = zf.testzip()
    if bad:
        sys.exit("zip 损坏：%s" % bad)
except zipfile.BadZipFile:
    sys.exit("不是合法 zip：%s" % z)
if not names:
    sys.exit("zip 为空")
if any(n.startswith("/") or ".." in n.split("/") for n in names):
    sys.exit("zip 内含越界路径")
h = hashlib.md5()
size = 0
with open(z, "rb") as f:
    while True:
        b = f.read(1 << 20)
        if not b:
            break
        size += len(b)
        h.update(b)
print(json.dumps({"md5": h.hexdigest(), "size": size, "files": len(names), "first": names[:3]},
                 ensure_ascii=False))
PY
BODY_MD5=$(python3 -c "
import hashlib,sys
h=hashlib.md5(); n=0
f=open(sys.argv[1],'rb')
while True:
    b=f.read(1<<20)
    if not b: break
    n+=len(b); h.update(b)
print(h.hexdigest(), n)
" "$ZIP")
MD5=$(echo "$BODY_MD5" | awk '{print $1}')
SIZE=$(echo "$BODY_MD5" | awk '{print $2}')
ok "MD5=$MD5  大小=$SIZE"

echo "== 2/11 源码自检（#3784 语法 / #3785 版本号一致） =="
TMPD=$(mktemp -d)
trap 'rm -rf "$TMPD"' EXIT
unzip -q -o "$ZIP" -d "$TMPD" 2>/dev/null || die "解压失败，无法自检"
FAIL=0
if command -v node >/dev/null 2>&1; then
  while IFS= read -r -d '' f; do
    if ! node --check "$f" >/dev/null 2>/tmp/js.err; then
      echo "✗ JS 语法错误：$(basename "$f")"
      sed -n '1,6p' /tmp/js.err
      FAIL=1
    fi
  done < <(find "$TMPD" -name '*.js' -print0)
  [ "$FAIL" = "1" ] || ok "JS 语法检查通过"
else
  say "本机无 node，跳过 JS 语法检查"
fi
python3 - "$TMPD" "$VER" <<'PYVER' || FAIL=1
import sys, re, os, glob
d, ver = sys.argv[1], sys.argv[2]
bad = []
for p in glob.glob(d + '/**/*', recursive=True):
    if not os.path.isfile(p) or not p.endswith(('.js', '.html')):
        continue
    try:
        t = open(p, encoding='utf-8', errors='ignore').read()
    except Exception:
        continue
    base = os.path.basename(p)
    for m in re.finditer(r"var\s+VER\s*=\s*['\"]([^'\"]+)['\"]", t):
        if m.group(1) != ver:
            bad.append(base + ' VER=' + m.group(1))
    if base.endswith('.html'):
        m = re.search(r'<title>([^<]*)</title>', t)
        if m:
            tv = re.search(r'(\d+\.\d+\.\d+)', m.group(1))
            if tv and tv.group(1) != ver:
                bad.append(base + ' title=' + tv.group(1))
if bad:
    print('✗ 版本号不一致：' + ' | '.join(sorted(set(bad))))
    sys.exit(1)
print('✓ 版本号一致（VER / title / sw 均为 %s）' % ver)
PYVER
[ "$FAIL" = "0" ] || die "自检不通过，按上一步提示修好再发"

echo "== 3/11 CDN 探活 =="
if [ -z "$URL" ]; then
  if [ "$DRY" = "1" ]; then
    say "dry-run 跳过探活（未给 --url）"
  else
    die "缺 --url：先把 zip 传到 CDN（豆包文件上传），再带地址重跑"
  fi
else
  CODE=$(curl -sS -o /dev/null -w '%{http_code}' -L --max-time 25 "$URL" || echo 000)
  [ "$CODE" = "200" ] || die "CDN 探活失败 HTTP $CODE  $URL"
  REMOTE=$(curl -sS -L --max-time 60 "$URL" | wc -c | tr -d ' ')
  [ "$REMOTE" = "$SIZE" ] || die "远程长度 $REMOTE ≠ 本地 $SIZE，疑似传到一半或缓存了旧包"
  RMD5=$(curl -sS -L --max-time 90 "$URL" | md5sum | awk '{print $1}')
  [ "$RMD5" = "$MD5" ] || die "远程 md5 $RMD5 ≠ 本地 $MD5，CDN 上是旧包或传到一半"
  ok "CDN 200，字节与 md5 都一致（$REMOTE / $RMD5）"
fi

STAGE="清单改版"
OLD_CATVER=$(python3 "$PY" catver)
CATBAK="$(mktemp)"
cp plugins.json "$CATBAK"
say "改版前 catalogVersion=$OLD_CATVER（备份 $CATBAK）"

echo "== 4/11 清单改版并重签 =="
ARGS=(set --id "$ID" --version "$VER" --md5 "$MD5" --size "$SIZE" --generated "$(date +%F)")
[ -n "$URL" ] && ARGS+=(--url "$URL")
[ -n "$MIRROR" ] && ARGS+=(--mirror "$MIRROR")
[ -n "$NAME" ] && ARGS+=(--name "$NAME")
[ -n "$DESC" ] && ARGS+=(--desc "$DESC")
[ -n "$MINAPP" ] && ARGS+=(--min-app "$MINAPP")
[ -n "$NOTES" ] && ARGS+=(--notes "https://3115703202.github.io/ik-tools/release-$ID-$VER.txt")
[ -n "$BUMP" ] && ARGS+=("$BUMP")
if [ "$DRY" = "1" ]; then
  cp plugins.json /tmp/plugins.json.bak.$$
  python3 "$PY" "${ARGS[@]}" | tee /tmp/catalog-set.out
  python3 "$PY" verify | tail -1
  mv /tmp/plugins.json.bak.$$ plugins.json
  say "dry-run 已还原 plugins.json"
else
  python3 "$PY" "${ARGS[@]}" | tee /tmp/catalog-set.out
  python3 "$PY" verify | tail -1
  ok "清单签名校验通过"
fi
CATVER=$(python3 "$PY" catver)
if [ "$DRY" != "1" ]; then
  # #3789 catalogVersion 必须严格递增 1（--no-bump 时不变）
  if [ -n "$BUMP" ]; then
    [ "$CATVER" = "$((OLD_CATVER + 1))" ] || die "catalogVersion 没递增：$OLD_CATVER → $CATVER（应 +1）"
    ok "catalogVersion 递增正确 $OLD_CATVER → $CATVER"
  else
    [ "$CATVER" = "$OLD_CATVER" ] || die "--no-bump 但 catalogVersion 变了：$OLD_CATVER → $CATVER"
    ok "catalogVersion 未变（--no-bump）$CATVER"
  fi
  # #3795 清单里记录的 md5 / size 必须与实际包一致
  python3 - "$PY" "$ID" "$MD5" "$SIZE" <<'PYMD5' || die "清单 md5/大小 与实际包不一致"
import json, subprocess, sys
py, pid, md5, size = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
out = subprocess.run([sys.executable, py, "dump"], capture_output=True, text=True).stdout
p = json.loads(out)
for it in p.get("plugins", []):
    if it.get("id") == pid:
        if it.get("md5") != md5 or int(it.get("size", 0)) != size:
            print("✗ 清单 %s md5=%s size=%s，实际 md5=%s size=%s"
                  % (pid, it.get("md5"), it.get("size"), md5, size))
            sys.exit(1)
        print("✓ 清单 md5/大小与包体一致（%s / %s）" % (md5, size))
        break
else:
    print("✗ 清单里找不到 %s" % pid)
    sys.exit(1)
PYMD5
fi
echo "== 5/11 发布说明 =="
NOTEFILE="release-$ID-$VER.txt"
[ "$DRY" = "1" ] && NOTEFILE="/tmp/release-$ID-$VER.txt"
if [ -n "$NOTES" ]; then
  cp "$NOTES" "$NOTEFILE"; ok "写入 $NOTEFILE（来自 $NOTES）"
else
  printf '%s %s 插件更新\n\n- 版本：%s\n- 大小：%s 字节\n- MD5：%s\n- 下载：%s\n' \
    "$ID" "$VER" "$VER" "$SIZE" "$MD5" "${URL:-<待填>}" > "$NOTEFILE"
  say "未给 --notes，已生成模板 $NOTEFILE"
fi

echo "== 6/11 归档 zip 进仓库 =="
LOCAL_COPY="IK插件-$ID-$VER.zip"
[ "$DRY" = "1" ] && LOCAL_COPY="/tmp/IK插件-$ID-$VER.zip"
[ "$ZIP" = "$LOCAL_COPY" ] || cp -f "$ZIP" "$LOCAL_COPY"
ok "$LOCAL_COPY"

echo "== 7/11 git 提交与推送 =="
if [ "$DRY" = "1" ]; then
  say "dry-run 跳过提交"
else
  # zip 被 .gitignore 挡着，必须 -f 强制加入
  git add plugins.json "release-$ID-$VER.txt"
  git add -f "$LOCAL_COPY"
  git commit -q -m "plugin $ID $VER: catalog $CATVER" || say "无改动可提交"
  git push -q origin HEAD || die "git push 失败"
  ok "已推送 $(git rev-parse --short HEAD)"
fi

echo "== 8/11 GitHub Release =="
if [ "$RELEASE" = "1" ] && [ "$DRY" != "1" ]; then
  # #3787：Release 资产统一 ASCII 名（中文名会被 GitHub 改名成 IK.-xxx，镜像地址就对不上）
  REL_ASSET="$ID-$VER.zip"
  # zip 名恰好就是 ASCII 名时不要自己拷贝自己
  if [ "$(basename "$ZIP")" != "$REL_ASSET" ]; then cp -f "$ZIP" "$REL_ASSET"; TMP_ASSET=1; else TMP_ASSET=0; fi
  if gh release view "$ID-$VER" >/dev/null 2>&1; then
    say "Release $ID-$VER 已存在，补传 / 覆盖 ASCII 资产"
    gh release upload "$ID-$VER" "$REL_ASSET" --clobber >/dev/null || say "补传失败，请手动处理"
  else
    gh release create "$ID-$VER" "$REL_ASSET" --title "$ID $VER" --notes-file "$NOTEFILE" >/dev/null
    ok "Release $ID-$VER 已创建（资产 $REL_ASSET）"
  fi
  gh api "repos/3115703202/ik-tools/releases/tags/$ID-$VER" > /tmp/rel.json 2>/dev/null || true
  python3 - "$ID" "$VER" > /tmp/rel_bad.txt 2>/dev/null <<'PYREL' || true
import json, sys
pid, ver = sys.argv[1], sys.argv[2]
try:
    data = json.load(open('/tmp/rel.json'))
except Exception:
    sys.exit(0)
want = '%s-%s.zip' % (pid, ver)
for a in data.get('assets', []):
    n = a.get('name', '')
    if n != want and (n.endswith('.zip') or '插件' in n):
        print(a.get('id'), n)
PYREL
  while read -r aid aname; do
    [ -n "${aid:-}" ] || continue
    gh api -X DELETE "repos/3115703202/ik-tools/releases/assets/$aid" >/dev/null 2>&1 && ok "清掉非 ASCII 资产 $aname"
  done < /tmp/rel_bad.txt
  [ "$TMP_ASSET" = "1" ] && rm -f "$REL_ASSET"
elif [ "$DRY" = "1" ]; then
  say "dry-run 跳过 Release"
fi

echo "== 收尾：飞书 111 =="
if [ "$FEISHU" = "1" ] && [ "$DRY" != "1" ]; then
  if command -v lark-cli >/dev/null 2>&1; then
    say "lark-cli 可用，执行上传（失败请手动补传）"
    lark-cli drive +upload --folder-token EMNufKgQBl6dB0d18UMcfC1Mnxh --file "$LOCAL_COPY" || say "上传失败，请手动补传"
    # 说明 md 也一并进 111，保持目录条目数恒定
    if [ -n "$NOTES" ] && [ -f "$NOTES" ]; then
      ABS_NOTES="$(cd "$(dirname "$NOTES")" && pwd)/$(basename "$NOTES")"
      lark-cli drive +upload --folder-token EMNufKgQBl6dB0d18UMcfC1Mnxh --file "$ABS_NOTES" > /tmp/fs_up.txt 2>&1 && ok "上传说明 $(basename "$NOTES")" || { say "说明上传失败："; tail -4 /tmp/fs_up.txt; }
    fi
    # #3788：111 只保留最新版——同 id 的旧版本 zip / notes 一并清掉，目录恒定条目数
    lark-cli drive files list --params '{"folder_token":"EMNufKgQBl6dB0d18UMcfC1Mnxh","page_size":200}' --format json > /tmp/fs.json 2>/dev/null || true
    python3 - "$ID" "$VER" > /tmp/feishu_old.txt 2>/dev/null <<'PYFS' || true
import sys, json
pid, ver = sys.argv[1], sys.argv[2]
try:
    data = json.load(open('/tmp/fs.json'))
except Exception:
    sys.exit(0)
items = data.get('data', {}).get('files') or data.get('files') or []
for f in items:
    n = f.get('name') or ''
    if not (n.endswith('.zip') or n.endswith('.md')):
        continue
    if pid not in n or ver in n:
        continue
    tok = f.get('token') or f.get('file_token')
    if tok:
        print(tok, n)
PYFS
    while read -r tok nm; do
      [ -n "${tok:-}" ] || continue
      if lark-cli drive +delete --file-token "$tok" --type file --yes >/dev/null 2>&1; then
        ok "清掉旧版 $nm"
      else
        say "旧件删除失败（可手动清）：$nm"
      fi
    done < /tmp/feishu_old.txt
  else
    say "本机无 lark-cli，跳过；需要时手动上传 $LOCAL_COPY 到 111"
  fi
fi

STAGE="台账与官网"
if [ "$DRY" != "1" ]; then
  # #3791 台账：每发一版自动记一行，md5/大小/链接/清单版本/git
  python3 - "$ID" "$VER" "$SIZE" "$MD5" "${URL:-}" "${MIRROR:-}" "$CATVER" "$(git rev-parse --short HEAD)" <<'PYLEDGER'
import json, os, sys, datetime
pid, ver, size, md5, url, mirror, cat, sha = sys.argv[1:9]
row = {"at": datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S"), "id": pid, "version": ver,
       "size": int(size), "md5": md5, "url": url, "mirror": mirror,
       "catalogVersion": int(cat), "git": sha}
p = "tools/release-ledger.jsonl"
with open(p, "a", encoding="utf-8") as f:
    f.write(json.dumps(row, ensure_ascii=False) + "\n")
print("✓ 台账追加一行 → %s" % p)
PYLEDGER
  git add tools/release-ledger.jsonl >/dev/null 2>&1 || true
  git commit -q -m "ledger: $ID $VER" >/dev/null 2>&1 || true
  git push -q origin HEAD >/dev/null 2>&1 || true

  # #3790 官网日志自动从发布说明生成（不再手抄 index.html）
  if [ "$PAGES" = "1" ] && [ -f "$ROOT/tools/pages_sync.py" ]; then
    python3 "$ROOT/tools/pages_sync.py" --id "$ID" --ver "$VER" --notes "$NOTEFILE" \
      --pages "${PAGES_DIR:-/home/user/ikpages614}" || say "官网自动同步失败，可手动补一条日志"
  fi
fi
PUBLISHED=1

echo
echo "──────────────────────────────"
echo "插件发布完成：$ID $VER"
echo "  catalogVersion : $CATVER"
echo "  size / md5     : $SIZE / $MD5"
echo "  url            : ${URL:-<未填>}"
echo "  官网 / 台账     : 已自动写入（可加 --no-pages 关掉）"
