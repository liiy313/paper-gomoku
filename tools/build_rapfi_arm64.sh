#!/usr/bin/env bash
# 从工程内附带的 Rapfi 0.44.01 源码构建 Android arm64-v8a 引擎可执行文件。
# 依赖：Android NDK r26b（或兼容版本）、cmake >= 3.18、ninja/make。
# 用法：ANDROID_NDK_HOME=/path/to/android-ndk-r26b bash tools/build_rapfi_arm64.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ] || [ ! -f "$NDK/build/cmake/android.toolchain.cmake" ]; then
  echo "请设置 ANDROID_NDK_HOME 指向 Android NDK（r26b 验证通过）" >&2
  exit 1
fi

BUILD_DIR="$ROOT/build/rapfi-arm64"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a/librapfi.so"
mkdir -p "$BUILD_DIR" "$(dirname "$OUT")"

cmake -S "$ROOT/third_party/rapfi/Rapfi" -B "$BUILD_DIR" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-26 \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DNO_MULTI_THREADING=ON \
  -DNO_COMMAND_MODULES=ON \
  -DUSE_NEON=ON \
  -DUSE_NEON_DOTPROD=OFF \
  -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"

cmake --build "$BUILD_DIR" --target rapfi -j"$(nproc)"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
"$STRIP" --strip-all -o "$OUT" "$BUILD_DIR/pbrain-rapfi"
chmod 755 "$OUT"
echo "已生成 $OUT"
readelf -lW "$OUT" | grep -E 'interpreter|LOAD'
readelf -dW "$OUT" | grep NEEDED