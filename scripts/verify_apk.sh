#!/usr/bin/env bash
# IK工具箱 5.0.1 · 静态验收脚本（Gradle 流水线产物）
# 用法: scripts/verify_apk.sh <apk路径>
# 逐条打印检查结果；任一失败则以非零码退出。
set -u

# ---- 工具链与基准常量（已验证环境，直接沿用） ----
BT=/home/user/.android-sdk/build-tools/34.0.0
AAPT2="$BT/aapt2"
APKSIGNER="$BT/apksigner"
REF_APK=/home/user/Doubao/chats/21887200059138/IK工具箱-4.5.61/IK工具箱-v4.5.61.apk
TOOLS_JAVA="$(cd "$(dirname "$0")/.." && pwd)/src/com/roomarchive/server/Tools.java"

EXPECT_PKG="com.roomarchive.server"
EXPECT_VC="244"
EXPECT_VN="5.0.1"
EXPECT_MIN="24"
EXPECT_TARGET="29"
EXPECT_SHA256="4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598"
EXPECT_TOOL_COUNT="76"

FAIL=0

pass() { printf '  [PASS] %s\n' "$1"; }
fail() { printf '  [FAIL] %s\n' "$1"; FAIL=1; }
section() { printf '\n== %s ==\n' "$1"; }

APK="${1:-}"
if [ -z "$APK" ]; then
  echo "用法: $0 <apk路径>" >&2
  exit 2
fi
if [ ! -f "$APK" ]; then
  echo "APK 不存在: $APK" >&2
  exit 2
fi
APK="$(cd "$(dirname "$APK")" && pwd)/$(basename "$APK")"
echo "验收 APK: $APK"

# ---- 1. aapt2 badging ----
section "1. badging（包名 / 版本 / SDK）"
BADGING="$("$AAPT2" dump badging "$APK" 2>/dev/null)"
echo "$BADGING" | grep -E "^package:|sdkVersion:|targetSdkVersion:" | sed 's/^/  /'

pkg="$(echo "$BADGING" | sed -nE "s/^package: name='([^']+)'.*/\1/p")"
vc="$(echo "$BADGING"  | sed -nE "s/^package:.*versionCode='([^']+)'.*/\1/p")"
vn="$(echo "$BADGING"  | sed -nE "s/^package:.*versionName='([^']+)'.*/\1/p")"
minsdk="$(echo "$BADGING" | sed -nE "s/^sdkVersion:'([^']+)'.*/\1/p")"
tgt="$(echo "$BADGING"    | sed -nE "s/^targetSdkVersion:'([^']+)'.*/\1/p")"

[ "$pkg" = "$EXPECT_PKG" ] && pass "package=$pkg" || fail "package 期望 $EXPECT_PKG，实际 $pkg"
[ "$vc"  = "$EXPECT_VC" ]  && pass "versionCode=$vc" || fail "versionCode 期望 $EXPECT_VC，实际 $vc"
[ "$vn"  = "$EXPECT_VN" ]  && pass "versionName=$vn" || fail "versionName 期望 $EXPECT_VN，实际 $vn"
[ "$minsdk" = "$EXPECT_MIN" ]   && pass "minSdk=$minsdk" || fail "minSdk 期望 $EXPECT_MIN，实际 $minsdk"
[ "$tgt" = "$EXPECT_TARGET" ]   && pass "targetSdk=$tgt" || fail "targetSdk 期望 $EXPECT_TARGET，实际 $tgt"

# ---- 2. 签名证书 SHA-256 ----
section "2. 签名证书（apksigner）"
SIGNER="$("$APKSIGNER" verify --print-certs "$APK" 2>&1)"
echo "$SIGNER" | sed 's/^/  /'
if echo "$SIGNER" | grep -q "Verified using v1\|Verified using v2\|Verified using v3"; then
  pass "apksigner 校验通过"
else
  # apksigner verify 成功时无 "Verified" 字样也可能返回 0；以退出码为准
  if "$APKSIGNER" verify "$APK" >/dev/null 2>&1; then pass "apksigner verify 退出码 0"; else fail "apksigner verify 未通过"; fi
fi
sha="$(echo "$SIGNER" | sed -nE 's/.*SHA-256 digest: ([0-9a-f]{64}).*/\1/p' | head -1)"
[ "$sha" = "$EXPECT_SHA256" ] && pass "证书 SHA-256=$sha" || fail "证书 SHA-256 期望 $EXPECT_SHA256，实际 ${sha:-（未取到）}"

# ---- 3. dex 内存在 androidx/compose ----
section "3. Compose 类是否进入 dex"
compose_hits="$(unzip -p "$APK" 'classes*.dex' 2>/dev/null | grep -a -c 'androidx/compose' || true)"
echo "  androidx/compose 字符串命中次数: $compose_hits"
[ "$compose_hits" -gt 0 ] && pass "dex 内存在 androidx/compose" || fail "dex 内未找到 androidx/compose"

# ---- 4. assets 与 v4.5.61 逐项对比（不缺项） ----
section "4. assets 清单对比（基准: $REF_APK）"
if [ ! -f "$REF_APK" ]; then
  fail "基准 APK 不存在: $REF_APK"
else
  mapfile -t REF_ASSETS < <(unzip -Z1 "$REF_APK" 'assets/*' 2>/dev/null | sort)
  mapfile -t CUR_ASSETS < <(unzip -Z1 "$APK" 'assets/*' 2>/dev/null | sort)
  echo "  基准 assets 项数: ${#REF_ASSETS[@]}；当前 assets 项数: ${#CUR_ASSETS[@]}"
  missing=0
  for a in "${REF_ASSETS[@]}"; do
    if ! printf '%s\n' "${CUR_ASSETS[@]}" | grep -Fxq "$a"; then
      echo "  [缺失] $a"; missing=$((missing+1)); FAIL=1
    fi
  done
  [ "$missing" -eq 0 ] && pass "基准 assets 全部存在，无缺项" || fail "缺失 $missing 项 assets"
  echo "  当前 assets 清单:"
  printf '    %s\n' "${CUR_ASSETS[@]}" | sed 's/^/    /'
fi

# ---- 5. 原生库清单 ----
section "5. 原生库（lib/）"
mapfile -t CUR_LIBS < <(unzip -Z1 "$APK" 'lib/*' 2>/dev/null | sort)
printf '  %s\n' "${CUR_LIBS[@]}"

check_lib() {
  local abi="$1" so="$2"
  if printf '%s\n' "${CUR_LIBS[@]}" | grep -Fxq "lib/$abi/$so"; then
    pass "lib/$abi/$so 存在"
  else
    fail "lib/$abi/$so 缺失"
  fi
}
check_lib arm64-v8a libnativegauss.so
check_lib arm64-v8a libtensorflowlite_jni.so
check_lib arm64-v8a libllama-cli.so
check_lib armeabi-v7a libnativegauss.so
check_lib armeabi-v7a libtensorflowlite_jni.so

bad_abi="$(printf '%s\n' "${CUR_LIBS[@]}" | grep -E '^lib/(x86|x86_64)/' || true)"
if [ -z "$bad_abi" ]; then
  pass "无 x86 / x86_64 原生库"
else
  fail "混入 x86/x86_64 原生库: $bad_abi"
fi

# ---- 6. Tools 注册表条目数 ----
section "6. Tools 注册表条目数"
if [ ! -f "$TOOLS_JAVA" ]; then
  fail "Tools.java 不存在: $TOOLS_JAVA"
else
  tool_count="$(grep -c 'new Tool(' "$TOOLS_JAVA")"
  echo "  $TOOLS_JAVA 中 new Tool( 计数: $tool_count"
  [ "$tool_count" = "$EXPECT_TOOL_COUNT" ] && pass "注册表条目数=$tool_count" || fail "注册表条目数期望 $EXPECT_TOOL_COUNT，实际 $tool_count"
fi

# ---- 7. zip 完整性 + 字节数 / MD5 ----
section "7. 包完整性与摘要"
if unzip -t "$APK" >/dev/null 2>&1; then
  pass "unzip -t 完整性校验通过"
else
  fail "unzip -t 完整性校验失败"
  unzip -t "$APK" | sed 's/^/  /'
fi
bytes="$(stat -c '%s' "$APK")"
md5="$(md5sum "$APK" | awk '{print $1}')"
echo "  字节数: $bytes"
echo "  MD5:    $md5"

section "结论"
if [ "$FAIL" -eq 0 ]; then
  echo "✅ 全部检查通过"
  exit 0
else
  echo "❌ 存在失败项，见上方 [FAIL]"
  exit 1
fi
