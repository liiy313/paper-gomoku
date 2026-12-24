# 架构说明

## 1. 总体结构

应用是单模块 Android 工程（`:app`），采用 Kotlin + Jetpack Compose + 传统 View 兼容入口。核心数据与决策层均为本地执行，不依赖远程服务。

```text
app/src/main/java/com/papergomoku/
├─ MainActivity.kt                 # 旧版兼容入口：全自动代脑 / 专业分析
├─ v3/ShellActivity.kt             # V3「晴纸墨青」主壳：首页、分析、问棋、模型、设置
├─ model/                          # GameState、Coord、AnalysisTier、ThreatDetector 等纯数据与规则
├─ engine/                         # 真实引擎适配、资源释放、编排与窗口化适配
├─ llm/                            # 本地模型目录、下载校验、llama-cli 单次/常驻会话、输出约束
├─ service/                        # 分析、教练、复盘、基准、对手评价等业务服务
├─ v3/
│  ├─ match/                       # MatchController、棋盘几何、PaperBoardView 与放大镜
│  ├─ analysis/                    # AnalysisController 与分析页状态
│  ├─ chat/                        # ChatController、上下文构造、输出清洗
│  ├─ models/                      # ModelsController 与模型管理状态
│  ├─ settings/                    # SettingsController 与偏好
│  ├─ pages/                       # 首页 / 分析 / 问棋 / 模型 / 设置页面
│  ├─ liquid/ & components/ & glass/ & theme/  # 液态玻璃、滑轨、分段控件、主题令牌
│  └─ ShellActivity.kt             # 四页底部导航、Predictive Back、弹层协调
├─ ui/                             # 旧版 Activity 与 BoardView（兼容入口）
├─ settings/ & system/             # 偏好持久化、内存/电量/温度快照
└─ res/                            # 布局、主题、图标、壁纸
```

## 2. 落子决策链路（真实性边界）

1. 用户输入棋局或对手落点，`GameState` 保存 5–40 行列与黑白落子。
2. `ProAnalysisOrchestrator` / `MatchController` 根据统一 `AnalysisTier` 生成真实搜索预算：
   - Rapfi 主搜索与备选搜索时间；
   - PentaZen（15×15 标准交替）与 blupig（15–20 正方形）验证；
   - 高/极高/Ultra Max 的额外复核与语言模型阶段。
3. 引擎输出经坐标合法性、禁手/占用、兼容范围校验后形成候选；引擎不足 3 个候选时才用确定性棋型扫描补位并明确标注“非引擎”。
4. **实际落子推荐只来自棋力引擎**。语言模型只负责解释、审查、复盘与问棋问答，不能覆盖引擎落点。

## 3. 引擎适配

- **Rapfi**：`START N`（5–22）整盘精确；矩形或 >22 使用 N×N 承载并把填充格以 `YXBLOCK` 封禁；最大 40×40 使用最多 4 个 22×22 重叠窗口分段估计并标注“非整盘精确”。所有返回坐标都会验证在实际棋盘与禁用点之外。
- **PentaZen**：只对 15×15、标准交替轮到分析方的局面启用；其他尺寸/矩形/非交替明确跳过并说明原因。
- **blupig-gomoku**：接受 15–20 正方形和任意黑白分布；矩形与非 15–20 明确跳过。
- 三者是独立进程/不同代码，均作为 16 KB 页对齐 ARM64 可执行文件放入 `jniLibs`，通过标准输入输出协议通信并带超时/取消清理。

## 4. 本地语言模型链路

- `ModelCatalog` 声明三个模型的来源、精确字节数、SHA-256、量化与许可证。
- `ModelDownloadManager` 负责下载、暂停/继续、Range 断点续传、失败重试、大小与 SHA-256 校验、删除与元数据签名；模型权重存于应用私有目录，不进入 APK/仓库。
- `LlamaCli` 负责单次任务，`ResidentLlamaSession` 负责问棋常驻会话：以本地子进程调用 `libllama-cli.so`，同一模型保留权重、每轮清空上下文；切换模型、停止、页面释放或主动卸载时关闭进程并释放内存。
- DeepSeek 专用策略：GGUF 原生模板、最低 512 token、`--reasoning-budget 128`、`temperature 0`；解析兼容 `</think>` 和 `[End thinking]`，取最后一个结束标记后的正文；无结束标记判定未完成且不展示内部思考。
- `ChatContextBuilder` 按普通对话 / 身份 / 棋局构造上下文；`ChatOutputGuard` 与 `LlmGuard` 负责结束符截断、伪造对话/角色/Markdown 清理、坐标与数值事实约束。
- `LocalInferenceCoordinator` 负责语言模型与棋力引擎之间的资源优先级：棋力引擎需要资源时可以暂停、终止或释放语言模型任务。

## 5. 界面与交互

- **主题**：「晴纸墨青」设计令牌位于 `v3/theme/`，支持浅色/深色与精简动效降级。
- **液态玻璃**：以 Haze 2.3.0 与本地 Backdrop 2.0.2 / Shapes 1.2.1 AAR 实现折射/模糊材质；底部导航与分段控件使用统一连续滑动模型。
- **五档滑轨**：`LiquidCodex.kt` 原生 Compose Canvas 实现连续拖动、越界跟手、弹簧吸附、点击切换与 Ultra Max 视觉。
- **放大镜**：`PaperBoardView` 长按后按手指位移逐格调整准星，移出棋盘继续夹紧控制；松手只按准星目标是否为有效空位落子，CANCEL 不落子。
- **预测性返回**：`ShellActivity` 与 `LiquidBack.kt` 管理多级弹层/二级页的返回进度、提交与取消；一级页交还系统 Back-to-Home。

## 6. 测试体系

- JVM 单元测试：棋局规则、坐标、档位、威胁检测、输出清洗、导出与状态机。
- Robolectric UI 测试：四页布局、交互、滑杆、放大镜、返回回调与截图（非真机）。
- 真实引擎 / 真实 GGUF 集成测试：仅在提供环境变量时执行，缺失时条件跳过；真实模型双题与常驻三轮问棋对 DeepSeek 设置硬断言。
- 构建校验：Debug/Release 构建、`lintDebug`、APK ZIP 完整性、ABI、16 KB 对齐与 V2 签名。
