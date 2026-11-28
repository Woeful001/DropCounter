#!/usr/bin/env bash
# 一键获取最小编译工具链（约 120MB）：build-tools 34 + platform 35(android.jar) + 独立 R8
# 只需要 JDK 11+；不装 Android Studio、不装 sdkmanager。
set -euo pipefail

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
# 工具链随项目走：默认用项目内 .sdk（可用 ANDROID_SDK_DEMO 覆盖）
SDK="${ANDROID_SDK_DEMO:-$PROJ/.sdk}"
mkdir -p "$SDK"
cd "$SDK"

[ -f build-tools_r34.zip ] || curl -fL --retry 3 -o build-tools_r34.zip \
  https://dl.google.com/android/repository/build-tools_r34-windows.zip
[ -f platform-35.zip ] || curl -fL --retry 3 -o platform-35.zip \
  https://dl.google.com/android/repository/platform-35_r02.zip
[ -f r8.jar ] || curl -fL --retry 3 -o r8.jar \
  https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.5.34/r8-9.5.34.jar

python - "$SDK" <<'PY'
import os, sys, zipfile
sdk = sys.argv[1]
for z, d in (("build-tools_r34.zip", "bt"), ("platform-35.zip", "plat")):
    target = os.path.join(sdk, d)
    if not os.path.isdir(target):
        os.makedirs(target, exist_ok=True)
        with zipfile.ZipFile(os.path.join(sdk, z)) as f:
            f.extractall(target)
        print("extracted", z, "->", d)
PY

for f in "$SDK/bt/android-14/aapt2.exe" "$SDK/bt/android-14/zipalign.exe" \
         "$SDK/plat/android-35/android.jar" "$SDK/r8.jar"; do
  [ -e "$f" ] || { echo "缺少: $f"; exit 1; }
done
echo "工具链就绪: $SDK"
