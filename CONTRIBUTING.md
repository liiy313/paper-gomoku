# 参与贡献（CONTRIBUTING）

感谢你关注《纸上五子棋 AI 助手》。提交 Issue 或 Pull Request 前，请先阅读本文件与 [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)。

## 开发环境

- **JDK 21**（项目使用 Java 21 工具链）
- **Android SDK**：`platforms;android-37.2`、`build-tools;37.0.0`
- **Gradle**：使用仓库内 `./gradlew`（Gradle 9.9.4 wrapper）
- 重新编译原生引擎时另需 **Android NDK r26b**（或兼容版本）
- 平台：Linux / macOS / Windows 均可构建（Windows 使用 `gradlew.bat`）；CI 在 Ubuntu 上运行

```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
```

## 构建与测试

```bash
# 全量 JVM / Robolectric 单元与 UI 测试
./gradlew testDebugUnitTest --no-daemon --max-workers=2 --console=plain

# Android Lint
./gradlew lintDebug --no-daemon --max-workers=2 --console=plain

# Debug APK（签名与 16 KB 对齐校验）
bash tools/build-and-verify-apk.sh

# Release APK（未配置 keystore.properties 时为未签名包）
./gradlew assembleRelease --no-daemon --max-workers=2 --console=plain
```

真实引擎与真实 GGUF 集成测试需要显式提供环境变量，否则相关断言自动跳过，不冒充实际执行：

```bash
RAPFI_TEST_BINARY=/path/pbrain-rapfi \
PENTAZEN15_TEST_BINARY=/path/pbrain-PentaZen15 \
BLUPIG_TEST_BINARY=/path/pbrain-blupig \
LLAMA_CLI_TEST_BINARY=/path/llama-cli \
LLM_TEST_MODELS_DIR=/path/to/gguf-models \
./gradlew testDebugUnitTest --no-daemon --max-workers=2 --console=plain
```

完整环境说明、原生库重建与常见问题见 [docs/BUILDING.md](docs/BUILDING.md)。

## 代码与提交规范

- Kotlin 代码使用 4 空格缩进；注释与用户可见文案以清晰中文为主，技术标识符使用英文。
- 不提交构建产物、个人机器绝对路径、真实设备序列号、签名密钥或模型权重。
- 不伪造引擎/模型数据：取不到指标就不显示；语言模型不参与实际落子决策。
- UI 或交互修改请补充对应 JVM / Robolectric 回归测试；真实引擎/模型协议修改请补充可离线重复的测试或假 CLI 协议测试。
- 一个 PR 尽量聚焦一个主题；避免把功能改动、大规模格式化和无关重构混在一起。
- 提交信息建议使用简短祈使句，例如 `fix(chat): ...`、`feat(ui): ...`、`docs: ...`。

## Pull Request 检查清单

- [ ] 已运行 `./gradlew testDebugUnitTest lintDebug assembleDebug`
- [ ] 新增/修改的行为有对应测试，或在 PR 中说明无法自动化的真机验证项
- [ ] 未提交 `keystore/`、`keystore.properties`、`*.jks`、`*.gguf`、构建缓存或本地路径
- [ ] 更新了相关文档（README / CHANGELOG / THIRD_PARTY_NOTICES 等，如适用）
- [ ] 第三方代码或资源变更已核对许可证并更新归属说明

## 许可证

提交贡献即表示你同意以 **GNU GPL v3.0**（见 [LICENSE](LICENSE)）授权你的贡献。新增第三方代码或资源必须与本项目 GPL-3.0 兼容，并在 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 中补充归属、来源与许可证。
