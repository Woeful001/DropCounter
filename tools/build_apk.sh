#!/usr/bin/env bash
# 不依赖 Gradle / Android Studio 的最小构建脚本：
# aapt2 编译资源 -> aapt2 link 出 APK 骨架 -> javac -> d8 出 dex -> 塞进 APK -> zipalign -> apksigner 签名
set -euo pipefail

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
# 工具链随项目走：默认用项目内 .sdk（可用 ANDROID_SDK_DEMO 覆盖）
SDK="${ANDROID_SDK_DEMO:-$PROJ/.sdk}"
BT="$SDK/bt/android-14"
ANDROID_JAR="$SDK/plat/android-35/android.jar"
cd "$PROJ"

PKG="com.yg.dropcounter"
VERSION_NAME="1.5"
VERSION_CODE="6"
OUT="dist"
APK="$OUT/DropCounter-$VERSION_NAME.apk"

for f in "$BT/aapt2.exe" "$BT/zipalign.exe" "$BT/lib/d8.jar" "$BT/lib/apksigner.jar" "$ANDROID_JAR"; do
  [ -e "$f" ] || { echo "缺少构建组件: $f"; exit 1; }
done

python -c "import shutil; shutil.rmtree('build', ignore_errors=True)"
mkdir -p build/gen build/classes build/dex "$OUT"

echo "[1/7] 生成图标"
python tools/make_icons.py >/dev/null

echo "[2/7] aapt2 compile 资源"
"$BT/aapt2.exe" compile --dir app/src/main/res -o build/res.zip

echo "[3/7] aapt2 link 生成 APK 骨架与 R.java"
python - "$PKG" <<'PY'
import sys
pkg = sys.argv[1]
src = open('app/src/main/AndroidManifest.xml', encoding='utf-8').read()
src = src.replace('<manifest ', '<manifest package="%s" ' % pkg, 1)
open('build/AndroidManifest.xml', 'w', encoding='utf-8').write(src)
PY
"$BT/aapt2.exe" link \
  -o build/base.apk \
  -I "$ANDROID_JAR" \
  --manifest build/AndroidManifest.xml \
  -R build/res.zip \
  --auto-add-overlay \
  --java build/gen \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME"

echo "[4/7] javac 编译 Java 源码"
find app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -classpath "$ANDROID_JAR" -d build/classes @build/sources.txt

echo "[5/7] d8 生成 classes.dex"
CLASSES=$(find build/classes -name '*.class')
# 独立 R8（build-tools 34 自带的 d8 与 JDK 25 编译产物不兼容，会 NPE）
D8_CP="$SDK/r8.jar"
[ -e "$D8_CP" ] || D8_CP="$BT/lib/d8.jar"
java -cp "$D8_CP" com.android.tools.r8.D8 \
  --release --min-api 24 --lib "$ANDROID_JAR" --output build/dex $CLASSES

echo "[6/7] 打包 + zipalign"
python tools/pack_apk.py build/base.apk build/dex/classes.dex build/unsigned.apk
"$BT/zipalign.exe" -f 4 build/unsigned.apk build/aligned.apk

echo "[7/7] 签名"
if [ ! -f tools/dropcounter.jks ]; then
  keytool -genkeypair -v \
    -keystore tools/dropcounter.jks \
    -storetype PKCS12 \
    -alias dropcounter \
    -keyalg RSA -keysize 2048 -validity 10950 \
    -storepass dropcounter -keypass dropcounter \
    -dname "CN=YG Drop Counter, OU=YG, O=YG, L=Local, ST=Local, C=CN" >/dev/null 2>&1
fi
java -jar "$BT/lib/apksigner.jar" sign \
  --ks tools/dropcounter.jks \
  --ks-key-alias dropcounter \
  --ks-pass pass:dropcounter \
  --key-pass pass:dropcounter \
  --out "$APK" \
  build/aligned.apk

java -jar "$BT/lib/apksigner.jar" verify --print-certs "$APK" | head -5
ls -lh "$APK"
echo "构建完成: $APK"
