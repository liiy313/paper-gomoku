# 构建辅助脚本

- `build-and-verify-apk.sh`：运行 `testDebugUnitTest`、`lintDebug`、`assembleDebug`，再校验 Debug APK 的签名与 16 KB 页对齐。需要 JDK 21、Android SDK Platform 37.2 与 Build-Tools 37.0.0。
- `build_rapfi_arm64.sh`：从 `third_party/rapfi/Rapfi` 重新构建 Android arm64-v8a 版 `librapfi.so`，需要 Android NDK r26b（或兼容版本）。
- PentaZen、blupig-gomoku 与 llama.cpp 的宿主/Android 构建说明见 `third_party/SOURCES.md`。

脚本中的工具路径全部来自环境变量，不包含任何个人机器路径或签名密钥。
