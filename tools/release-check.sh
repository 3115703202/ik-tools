#!/usr/bin/env bash
# IK工具箱 发布前自检：版本一致性 + 全部下载点探活 + 清单签名 + APK 校验
# 用法：bash tools/release-check.sh [APK路径]
set -u
cd "$(dirname "$0")/.."
APK="${1:-}"
FAIL=0
ok(){ printf '  ✓ %s\n' "$1"; }
bad(){ printf '  ✗ %s\n' "$1"; FAIL=$((FAIL+1)); }

echo "== 1. 版本一致性"
V=$(python3 -c "import json;v=json.load(open('latest.json'))['version'];print(v[1:] if v.startswith('v') else v)")
C=$(python3 -c "import json;print(json.load(open('latest.json'))['versionCode'])")
VT=$(cat version.txt | tr -d '\r\n')
[ "$V" = "$VT" ] && ok "version.txt=$VT 与 latest.json=$V 一致" || bad "version.txt=$VT 与 latest.json=$V 不一致"
PAGES="${PAGES_DIR:-/home/user/ikpages614}"
SITEINDEX="$PAGES/index.html"
[ -f "$SITEINDEX" ] || SITEINDEX="index.html"
python3 - "$C" "$SITEINDEX" <<'PY' && ok "index.html OTA 标记与清单一致（$SITEINDEX）" || bad "index.html OTA 标记与清单不一致"
import re,sys
c=int(sys.argv[1]); s=open(sys.argv[2],encoding='utf-8').read()
m=re.search(r'IK-OTA:VER=([^|]+)\|CODE=(\d+)\|URL=(\S+)',s)
sys.exit(0 if m and int(m.group(2))==c else 1)
PY
grep -q "$VT" "$SITEINDEX" && ok "首页可见版本号=$VT" || bad "首页没有 $VT"

echo "== 2. 清单与签名"
python3 - <<'PY' && ok "plugins.json 签名校验通过" || bad "plugins.json 签名校验失败"
import json,base64,subprocess,sys
d=json.load(open('plugins.json'));pl=d['payload'];sig=d['signature']
open('/tmp/_pl.bin','wb').write(base64.b64decode(pl))
open('/tmp/_sig.bin','wb').write(base64.b64decode(sig))
key='../.secrets/catalog_ec.key'
if not __import__('os').path.exists('/tmp/_pub.pem'):
    try:
        open('/tmp/_pub.pem','wb').write(subprocess.check_output(['openssl','ec','-in',key,'-pubout'],stderr=subprocess.DEVNULL))
    except Exception:
        pass
r=subprocess.run(['openssl','dgst','-sha256','-verify','/tmp/_pub.pem','-signature','/tmp/_sig.bin','/tmp/_pl.bin'],capture_output=True,text=True)
sys.exit(0 if r.returncode==0 else 1)
PY

echo "== 3. APK"
if [ -n "$APK" ] && [ -f "$APK" ]; then
  M=$(md5sum "$APK" | cut -d' ' -f1)
  LM=$(python3 -c "import json;print(json.load(open('latest.json'))['md5'])")
  [ "$M" = "$LM" ] && ok "APK MD5 与清单一致（$M）" || bad "APK MD5=$M 与清单 $LM 不一致"
  HOME_SDK="${ANDROID_HOME:-/home/user/.android-sdk}"
  BT=$(ls -d "$HOME_SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
  if [ -n "$BT" ] && [ -x "$BT/apksigner" ]; then
    "$BT/apksigner" verify "$APK" >/dev/null 2>&1 && ok "APK 签名有效" || bad "APK 签名无效"
  fi
else
  printf '  - 未传 APK，跳过包校验\n'
fi

echo "== 4. 全部下载点探活（按线上清单）"
python3 - <<'PY'
import json,urllib.request,concurrent.futures
live="https://3115703202.github.io/ik-tools/"
def get(u,n=3):
    for _ in range(n):
        try:
            r=urllib.request.urlopen(urllib.request.Request(u,headers={'User-Agent':'ik-check'}),timeout=60)
            return r.status, len(r.read())
        except Exception as e:
            err=e
    return 0, str(err)
l=json.load(open('latest.json'))
# latest.json 用 apk/full/note 三个短链字段；插件清单另在 plugins.json 的 base64 payload 里
urls=[('APK',l.get('apk') or l.get('apkUrl'),l['size']),
      ('完整包',l.get('full'),-1),('更新说明',l.get('note'),-1)]
try:
    import base64
    w=json.load(open('plugins.json'))
    cat=json.loads(base64.b64decode(w['payload']).decode('utf-8'))
    for p in cat.get('plugins',[]):
        urls.append((p['id']+' '+p['version'],p['url'],p.get('size',-1)))
        if p.get('url2'):
            urls.append((p['id']+' '+p['version']+' 镜像',p['url2'],-1))
except Exception as e:
    print('  - 插件清单读取失败，跳过插件探活：%s' % e)
bad=0
with concurrent.futures.ThreadPoolExecutor(6) as ex:
    futs={ex.submit(get,u):(n,u,s) for n,u,s in urls}
    for f in concurrent.futures.as_completed(futs):
        n,u,s=futs[f]; st,size=f.result()
        good = st==200 and (s<0 or size==s)
        print(('  ✓ ' if good else '  ✗ ')+f"{n} {st} {size}/{s}")
        if not good: bad+=1
import sys; sys.exit(1 if bad else 0)
PY
[ $? -eq 0 ] && ok "全部下载点可用" || bad "存在不可用下载点"

echo "== 5. 官网与镜像"
for u in "https://3115703202.github.io/ik-tools/latest.json" "https://raw.githubusercontent.com/3115703202/ik-tools/main/latest.json"; do
  code=$(curl -sS -o /tmp/_m.json -w '%{http_code}' --max-time 40 "$u?ts=$(date +%s)" || echo 000)
  lc=$(python3 -c "import json;print(json.load(open('/tmp/_m.json')).get('versionCode',0))" 2>/dev/null || echo 0)
  if [ "$code" = "200" ] && [ "$lc" = "$C" ]; then ok "$u 已同步 $C"; else bad "$u 未同步（HTTP $code, versionCode $lc）"; fi
done

echo
if [ $FAIL -eq 0 ]; then echo "自检通过，可以发布"; else echo "自检发现 $FAIL 项问题，先修再发"; fi
exit $FAIL
