#!/usr/bin/env bash
# 运行 JVM/Robolectric 测试、Lint 并构建、校验 Debug APK。
# 依赖：JDK 21、Android SDK（platforms;android-37.2、build-tools;37.0.0）。
# 用法：
#   JAVA_HOME=/path/to/jdk21 ANDROID_HOME=/path/to/android-sdk \
#     bash tools/build-and-verify-apk.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [ -z "${JAVA_HOME:-}" ]; then
  echo "请设置 JAVA_HOME 指向 JDK 21" >&2
  exit 1
fi
if [ -z "${ANDROID_HOME:-}" ]; then
  echo "请设置 ANDROID_HOME 指向 Android SDK" >&2
  exit 1
fi
export ANDROID_SDK_ROOT="$ANDROID_HOME"

BUILD_TOOLS_VERSION="${ANDROID_BUILD_TOOLS_VERSION:-37.0.0}"
BUILD_TOOLS="$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION"

./gradlew testDebugUnitTest lintDebug assembleDebug \
  --no-daemon --max-workers=2 --console=plain

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$APK"
"$BUILD_TOOLS/zipalign" -c -P 16 4 "$APK"
ls -lh "$APK"
sha256sum "$APK"
