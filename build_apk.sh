#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
BUILD_TOOLS="$ANDROID_HOME/build-tools/34.0.0"
PLATFORM_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
VERSION_NAME="8.1.6"

OUT_DIR="build_cli"
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/res_compiled" "$OUT_DIR/gen" "$OUT_DIR/classes" "$OUT_DIR/dex"

# Git Bash / MSYS 下生成的可执行包装是 .bat，需要显式带扩展名调用
D8="$BUILD_TOOLS/d8"
[[ -f "$BUILD_TOOLS/d8.bat" ]] && D8="$BUILD_TOOLS/d8.bat"
APKSIGNER="$BUILD_TOOLS/apksigner"
[[ -f "$BUILD_TOOLS/apksigner.bat" ]] && APKSIGNER="$BUILD_TOOLS/apksigner.bat"

"$BUILD_TOOLS/aapt2" compile --dir app/src/main/res -o "$OUT_DIR/res_compiled/res.zip"

"$BUILD_TOOLS/aapt2" link \
  -I "$PLATFORM_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --min-sdk-version 31 \
  --target-sdk-version 34 \
  --version-code 25 \
  --version-name "$VERSION_NAME" \
  --java "$OUT_DIR/gen" \
  -o "$OUT_DIR/app-unaligned.apk" \
  "$OUT_DIR/res_compiled/res.zip"

find app/src/main/java "$OUT_DIR/gen" -name "*.java" > "$OUT_DIR/sources.txt"
javac --release 17 -encoding UTF-8 -cp "$PLATFORM_JAR" -d "$OUT_DIR/classes" @"$OUT_DIR/sources.txt"

"$D8" --min-api 31 --lib "$PLATFORM_JAR" --output "$OUT_DIR/dex" $(find "$OUT_DIR/classes" -name "*.class")

if command -v zip >/dev/null 2>&1; then
  (cd "$OUT_DIR/dex" && zip -q -u ../app-unaligned.apk classes.dex)
else
  # 无 zip 时使用 JDK 自带 jar 工具写入 classes.dex
  jar --update --no-manifest --file "$OUT_DIR/app-unaligned.apk" -C "$OUT_DIR/dex" classes.dex
fi
"$BUILD_TOOLS/zipalign" -f -p 4 "$OUT_DIR/app-unaligned.apk" "$OUT_DIR/app-aligned.apk"

OUT_APK="$OUT_DIR/GoldPriceWidget-v${VERSION_NAME}.apk"

if [[ -n "${GOLDWIDGET_KEYSTORE_FILE:-}" ]]; then
  : "${GOLDWIDGET_KEYSTORE_PASSWORD:?请设置 GOLDWIDGET_KEYSTORE_PASSWORD}"
  : "${GOLDWIDGET_KEY_ALIAS:?请设置 GOLDWIDGET_KEY_ALIAS}"
  : "${GOLDWIDGET_KEY_PASSWORD:?请设置 GOLDWIDGET_KEY_PASSWORD}"
  "$APKSIGNER" sign \
    --ks "$GOLDWIDGET_KEYSTORE_FILE" \
    --ks-pass env:GOLDWIDGET_KEYSTORE_PASSWORD \
    --key-pass env:GOLDWIDGET_KEY_PASSWORD \
    --ks-key-alias "$GOLDWIDGET_KEY_ALIAS" \
    --out "$OUT_APK" \
    "$OUT_DIR/app-aligned.apk"
  "$APKSIGNER" verify --verbose "$OUT_APK"
  echo "已使用发布密钥签名: $OUT_APK"
elif [[ -f "${ANDROID_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}" ]]; then
  "$APKSIGNER" sign \
    --ks "${ANDROID_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --ks-key-alias androiddebugkey \
    --out "$OUT_APK" \
    "$OUT_DIR/app-aligned.apk"
  "$APKSIGNER" verify --verbose "$OUT_APK"
  echo "未配置发布密钥，已使用 Android debug 密钥签名（仅适合本地安装测试）: $OUT_APK"
else
  cp "$OUT_DIR/app-aligned.apk" "$OUT_APK"
  echo "未配置发布密钥且未找到 $HOME/.android/debug.keystore，输出未签名 APK: $OUT_APK" >&2
fi

echo "APK built successfully: $OUT_APK"
