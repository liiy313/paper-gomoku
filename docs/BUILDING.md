# 构建与测试指南

## 1. 环境要求

| 组件 | 版本 / 说明 |
|---|---|
| JDK | 21（`JAVA_HOME`） |
| Android SDK | `platforms;android-37.2`、`build-tools;37.0.0`（`ANDROID_HOME`） |
| Gradle | 仓库自带 `./gradlew`（Gradle 9.9.4 wrapper） |
| Android Gradle Plugin | 9.5.3 |
| Kotlin | 2.4.21（Compose 编译器插件） |
| Android NDK | 仅重新编译原生引擎时需要，r26b 验证通过 |

常用环境变量：

```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
```

## 2. 构建命令

Linux / macOS 使用 `./gradlew`；Windows PowerShell / CMD 使用 `gradlew.bat`。下文命令以 `./gradlew` 为例：

```bash
# 1) JVM / Robolectric 单元与 UI 回归
./gradlew testDebugUnitTest --no-daemon --max-workers=2 --console=plain

# 2) Android Lint
./gradlew lintDebug --no-daemon --max-workers=2 --console=plain

# 3) Debug APK
./gradlew assembleDebug --no-daemon --max-workers=2 --console=plain

# 4) Release APK
./gradlew assembleRelease --no-daemon --max-workers=2 --console=plain
```

或使用脚本一次完成测试、Lint、构建与签名/对齐校验：

```bash
bash tools/build-and-verify-apk.sh
```

输出路径：

- Debug：`app/build/outputs/apk/debug/app-debug.apk`
- Release：`app/build/outputs/apk/release/app-release.apk`（配置签名时）或 `app-release-unsigned.apk`（未配置签名时）

## 3. 签名配置

仓库**不包含任何发布私钥或密码**。需要自行签名 Release 时：

```bash
cp keystore.properties.example keystore.properties
# 编辑 keystore.properties 填入自己的 keystore 路径、别名与密码
```

`keystore.properties` 与 `keystore/` 已被 `.gitignore` 忽略。未配置时 Release 构建为未签名 APK，Debug 使用 Android 默认调试签名，适合本地与 CI 验证。

## 4. 测试说明

- 默认执行 JVM 单元测试与 Robolectric UI 测试；部分真实引擎、真实 GGUF 与截图证据测试在没有配置环境变量时会通过 `Assume` 条件跳过，不计为实际通过。
- **Robolectric 截图不是真机截图**；请勿将云端渲染结果当作真机验收。
- 真实引擎/模型测试可选环境变量：

| 环境变量 | 用途 |
|---|---|
| `RAPFI_TEST_BINARY` | x64 宿主 Rapfi 可执行文件（`pbrain-rapfi`） |
| `RAPFI_TEST_ENGINE_DIR` | 含 `config.toml` 与 NNUE 权重的引擎目录 |
| `PENTAZEN15_TEST_BINARY` | 15×15 x64 宿主 PentaZen 可执行文件 |
| `BLUPIG_TEST_BINARY` | x64 宿主 blupig-gomoku 可执行文件 |
| `RAPFI_TEST_NETWORK=1` | 开启真实网络下载条件测试（默认关闭） |
| `LLAMA_CLI_TEST_BINARY` | x64 宿主 `llama-cli` 可执行文件 |
| `LLM_TEST_MODELS_DIR` | 三个真实 GGUF 权重所在目录 |
| `LLM_TEST_REPORT` / `DEEPSEEK_TEST_REPORT` | 可选基准结果输出路径 |
| `M3_REAL_EVIDENCE` / `M3_SCREENSHOT_EVIDENCE` / `M4_SCREENSHOT_EVIDENCE` / `M5_SCREENSHOT_EVIDENCE` | 可选证据输出路径 |
| `FIVE_TIER_EVIDENCE` | 五档真实 Rapfi 预算验证输出路径 |

示例：

```bash
RAPFI_TEST_BINARY=/path/pbrain-rapfi \
RAPFI_TEST_ENGINE_DIR=/path/rapfi-engine \
PENTAZEN15_TEST_BINARY=/path/pbrain-PentaZen15 \
BLUPIG_TEST_BINARY=/path/pbrain-blupig \
LLAMA_CLI_TEST_BINARY=/path/llama-cli \
LLM_TEST_MODELS_DIR=/path/to/gguf-models \
./gradlew testDebugUnitTest --no-daemon --max-workers=2 --console=plain
```

## 5. 原生库与对应源码

APK 内的 `arm64-v8a` 原生库已随仓库提供：

- `app/src/main/jniLibs/arm64-v8a/librapfi.so`
- `app/src/main/jniLibs/arm64-v8a/libpentazen15.so`
- `app/src/main/jniLibs/arm64-v8a/libblupig.so`
- `app/src/main/jniLibs/arm64-v8a/libllama-cli.so`

对应源码快照位于 `third_party/`，版本、commit 与构建说明见 [third_party/SOURCES.md](../third_party/SOURCES.md)。重新编译 Rapfi ARM64 版本可使用：

```bash
ANDROID_NDK_HOME=/path/to/android-ndk-r26b bash tools/build_rapfi_arm64.sh
```

PentaZen 与 blupig-gomoku 的 x64 测试构建与 Android ARM64 构建参数见 `third_party/SOURCES.md`。原生库目标均为 PIE、16 KB 最大页对齐。

## 6. 模型权重

三个 GGUF 模型（合计约 2.0 GiB）**不随仓库或 APK 分发**。应用首次使用时在模型页由用户主动触发下载并校验字节数与 SHA-256；来源、精确大小、SHA-256 与许可证见 [licenses/MODELS-NOTICE.txt](../licenses/MODELS-NOTICE.txt)。

## 7. GitHub Actions

`.github/workflows/android.yml` 在 push 到 `main` / `master`、Pull Request 或手动触发时运行：

1. JDK 21 + Android SDK 37.2 / Build-Tools 37.0.0；
2. `testDebugUnitTest`；
3. `lintDebug`；
4. `assembleDebug`；
5. `apksigner verify` 与 `zipalign -c -P 16 4`；
6. 上传 Debug APK 与测试 / Lint 报告。

CI 不依赖任何仓库内私钥。
