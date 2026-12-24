# 纸上五子棋 AI 助手（Paper Gomoku AI）

> 面向普通作文纸方格的离线五子棋辅助 Android 应用 · 版本 **5.0.6**（`versionCode 20`）
>
> 包名 `com.papergomoku` · `minSdk 26`（Android 8.0）· `targetSdk 37` · 仅 `arm64-v8a` · 许可证 **GNU GPL v3.0**

纸上五子棋 AI 助手为真实纸笔对弈设计：你只需在手机屏幕上点出对手落子，应用即可调用真实五子棋引擎给出应手；也可以自由录入局面，使用分析、教练、复盘、对手评价和离线语言模型问棋。棋盘不限于 15×15，支持 **5–40 任意行列与矩形方格**。

> 仅供学习、研究与个人辅助练习。实际对局请遵守所在平台、学校或比赛规则；本项目按“现状”提供，不附带任何担保。

## 界面截图

以下为云主机 Robolectric 渲染截图（非一加 15 真机截图），用于展示「晴纸墨青」界面布局；部分动态动画与真机表现仍需设备验收。

| 首页 / 对局 | 战局分析 |
|---|---|
| ![首页](docs/screenshots/v5/redesign-home-308x672.png) | ![分析](docs/screenshots/v5/redesign-analysis-308x672.png) |

| 问棋 | 模型管理 |
|---|---|
| ![问棋](docs/screenshots/v5/redesign-chat-308x672.png) | ![模型](docs/screenshots/v5/redesign-models-308x672.png) |

| 设置 | 思考档位弹窗 |
|---|---|
| ![设置](docs/screenshots/v5/redesign-settings-308x672.png) | ![档位](docs/screenshots/v5/redesign-tier-ultramax-308x672.png) |

## 功能特性

- **纸面方格棋盘**：5–40 任意行列，支持矩形；双指缩放、平移、一键适应；长按液态放大镜逐格移动准星、松手精确落子；悔棋、清空、重开。
- **傻瓜式 AI 代脑**：打开先选执黑/执白；支持「AI 执黑 · 自动开局」「AI 执黑 · 我选首手」「AI 执白 · 后手」。对手落子后只需点出对方位置，AI 自动应手。
- **三专业棋力引擎**：Rapfi 0.44.01、PentaZen 0.4.18、blupig-gomoku，全部为随 APK 提供的真实 ARM64 独立可执行程序，不是同一引擎改名。引擎兼容范围与跳过原因在界面中如实显示。
- **五档统一强度**：低 / 中 / 高 / 极高 / Ultra Max。档位同时控制 Rapfi 主搜索与备选时间、验证引擎是否参与、额外复核、语言模型参与程度、深度与 token 预算；Ultra Max 支持停止并保留当前最优结果。
- **三本地离线语言模型**：Qwen2.5-1.5B-Instruct、DeepSeek-R1-Distill-Qwen-1.5B、MiniCPM4-0.5B-QAT，经 APK 内置 `llama.cpp` 本地 CPU 推理。模型不随 APK 分发，由用户在模型页主动下载并做大小与 SHA-256 校验，支持断点续传。
- **问棋 AI 助手**：基于当前真实棋局、引擎证据与最近对话进行多轮问答；普通寒暄、身份问题、棋局问题走不同上下文策略。**落子决策始终由五子棋引擎负责，语言模型只做解释、审查、复盘与问答**。
- **战局分析 / 教练 / 复盘**：推荐候选、双方局势、引擎指标、引擎分歧与复核记录、确定性棋型扫描、危险预警、逐步复盘、对手实时评价与综合强度评价。
- **模型与引擎管理**：下载 / 暂停 / 继续 / 取消 / 断点续传 / SHA-256 校验 / 删除 / 加载状态 / 真实内存占用 / 当前是否参与推理；真实引擎与模型基准测试，不伪造进度或状态。
- **「晴纸墨青」与液态玻璃**：暖白极简、墨青强调、暖杏推荐点；液态玻璃底部导航、液态分段控件、Codex 风格五档连续滑轨、预测性返回与精简动效降级。
- **离线与隐私**：无账号、无广告、无统计 SDK、无远程 AI API。应用仅申请 `INTERNET` 与 `ACCESS_NETWORK_STATE`，且只用于用户主动触发的模型下载。

## 5.0.6 修复重点（DeepSeek）

5.0.6 保留 DeepSeek 语言模型并修复其问棋反复失败的问题：

- 输出解析同时兼容 `</think>` 与 llama-cli 实际显示的 `[End thinking]`；多种结束标记并存时取最后一个结束标记后的正式正文。没有结束标记才判定思考未完成。
- 冷启动单次分析与常驻热会话统一按模型 ID 选择专用解析规则；失败时只显示诚实错误，不泄漏内部思考、性能统计或 CLI 原始日志。
- DeepSeek 单次分析与常驻问棋统一使用 GGUF 原生模板、最低 512 token 总预算、`--reasoning-budget 128` 与 `temperature 0` 确定性解码。
- 统一在 `<|im_end|>`、`<|im_start|>`、`<｜end▁of▁sentence｜>`、`</assistant>` 等结束符处截断伪造后续对话；清理行首“回答：”和 `**` / `__` 等 Markdown 残留。
- 棋局问题明确要求：没有引擎结果时直接说明尚未分析，禁止只复述用户问题。

真实 DeepSeek 权重的双题基准与常驻连续三轮问棋硬断言均通过；详见 [5.0.6 验证报告](docs/verification/5.0.6.md)。

## 安装

1. 从 GitHub Releases 下载正式 APK（仓库源码不提交 APK 二进制）。
2. 5.0.6 仅支持 `arm64-v8a`，最低 Android 8.0（API 26）。
3. 安装后首次打开先选择执黑或执白；需要语言模型时进入模型页手动下载并完成 SHA-256 校验。

**5.0.6 APK 校验值**

- 大小：`32,018,855` 字节
- SHA-256：`0532b45c383dfb4a9370d3df601c9cf11d6bcf201ee39aef9dd5b1df43518919`

## 构建与测试

环境要求：**JDK 21**、Android SDK `platforms;android-37.2`、`build-tools;37.0.0`；重新编译原生引擎另需 Android NDK r26b。完整说明见 [docs/BUILDING.md](docs/BUILDING.md)。

> Linux / macOS 使用 `./gradlew`；Windows PowerShell / CMD 使用 `gradlew.bat`（仓库同时提供两个 wrapper 脚本）。

```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_HOME=/path/to/android-sdk

./gradlew testDebugUnitTest --no-daemon --max-workers=2 --console=plain
./gradlew lintDebug --no-daemon --max-workers=2 --console=plain
./gradlew assembleDebug --no-daemon --max-workers=2 --console=plain
```

- Debug APK 输出：`app/build/outputs/apk/debug/app-debug.apk`。
- Release 构建：`./gradlew assembleRelease`。仓库不包含签名私钥；未配置 `keystore.properties` 时生成未签名 Release APK。需要签名时复制 `keystore.properties.example` 为 `keystore.properties` 并填写自己的 keystore，该文件已被 `.gitignore` 忽略，**切勿提交**。
- 真实引擎/真实 GGUF 集成测试默认在缺少环境变量时自动跳过；相关变量见 `docs/BUILDING.md`。

## 项目结构

```text
paper-gomoku/
├─ app/
│  ├─ src/main/java/com/papergomoku/   # 引擎、LLM、模型、服务、V3 页面与液态组件、旧版兼容 UI
│  ├─ src/main/assets/engine_fallback/ # Rapfi 首次启动内置回退资源（唯一保留的一份）
│  ├─ src/main/assets/licenses/        # 随 APK 分发的第三方许可与模型声明
│  ├─ src/main/jniLibs/arm64-v8a/      # librapfi / libpentazen15 / libblupig / libllama-cli
│  ├─ src/main/res/                    # 布局、主题、图标与壁纸资源
│  └─ src/test/java/com/papergomoku/   # JVM / Robolectric / 真实引擎与真实模型集成测试
├─ docs/                               # 构建、架构、截图与 5.0.6 验证报告
├─ third_party/                        # Rapfi / PentaZen / blupig / llama.cpp 对应源码快照
├─ licenses/                           # GPL / MIT / Apache / CC0 全文与模型声明
├─ tools/                              # 通用构建、校验与 Rapfi ARM64 重建脚本
├─ .github/                            # GitHub Actions、Issue 模板与 PR 模板
├─ CHANGELOG.md / CONTRIBUTING.md / SECURITY.md / CODE_OF_CONDUCT.md
├─ THIRD_PARTY_NOTICES.md
└─ LICENSE                             # GNU GPL v3.0
```

## 数据真实性与已知边界

1. **落子推荐**只来自真实引擎输出；候选不足时才使用明确标注的确定性棋型补位，语言模型不参与落子决策。
2. **深度 / 节点 / 评分 / 速度 / 耗时**均解析自真实引擎输出；取不到就不显示或明确说明，不伪造。
3. **胜率**仅提供由 Rapfi Eval 得到的保守区间，强制标注「低（未校准）」；未做大规模自对弈校准，也不单独估算平局概率。
4. **引擎兼容性**：Rapfi 在 5–22 正方形整盘精确，矩形或 >22 使用封禁填充 / 最多 4 个 22×22 重叠窗口的分段适配并明确标注；PentaZen 仅在 15×15 标准交替局面参与；blupig 仅接受 15–20 正方形。其他尺寸会如实跳过并显示原因。
5. **语言模型质量**：本地小模型可能出现错误或不完整表述；输出经过 `LlmGuard` 约束器清洗，界面显示的是真实生成状态，不使用固定文本伪装推理。实际棋力请以引擎结果为准。
6. **平台边界**：全程 CPU 推理，未接入 Vulkan、Hexagon NPU 或 QNN。5.0.6 的真实模型与真实引擎验证在 Linux x64 云主机完成，不冒充一加 15 真机结果；手机端耗时、内存、温度、ColorOS 行为与动态交互需在真机验收。
7. **自动化结果**：最终全量 JVM 回归 35 个测试类、196 项，121 项实际执行、75 项按环境条件跳过，0 失败、0 错误；lint 0 个阻断错误（仍有 Warning / Hint 提示）。

## 许可证与第三方

- 本项目自身源码：**GNU GPL v3.0**，全文见 [LICENSE](LICENSE)。选择 GPL-3.0 是为了与 Rapfi、blupig-gomoku 及 PentaZen 的 GPL 部分兼容。
- 第三方组件归属、源码快照与修改说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)、[third_party/SOURCES.md](third_party/SOURCES.md)。
- 模型权重不进入仓库；模型来源、版本、大小、SHA-256 与许可声明见 [licenses/MODELS-NOTICE.txt](licenses/MODELS-NOTICE.txt)。
- AndroidLiquidGlass / Backdrop 2.0.2 & Shapes 1.2.1、open-motion、Haze 2.3.0 等 UI 组件归属见第三方声明。

## 参与贡献

欢迎提交 Issue 与 Pull Request。提交前请阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与 [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)。安全问题请按 [SECURITY.md](SECURITY.md) 私下报告，不要公开贴出密钥、签名文件或可利用细节。
