# 第三方组件与许可声明（THIRD-PARTY NOTICES）

本项目自身源码以 **GNU GPL v3.0** 发布（见 [LICENSE](LICENSE)）。以下第三方组件、模型与资源随项目或 APK 使用；完整许可证文本位于 `licenses/`，APK 内同步一份于 `app/src/main/assets/licenses/`。

> 对应源码说明：Rapfi、PentaZen、blupig-gomoku 与 llama.cpp 的对应源码快照均保存在 `third_party/`；构建方式与修改说明见 [third_party/SOURCES.md](third_party/SOURCES.md)。

## 1. 棋力引擎与推理运行时

### 1.1 Rapfi 0.44.01

- 文件：`app/src/main/jniLibs/arm64-v8a/librapfi.so`、`app/src/main/assets/engine_fallback/config.toml`
- 上游：<https://github.com/dhbloo/rapfi>（commit `1387d1131219`）
- 版权：Rapfi developers（见 `third_party/rapfi/AUTHORS`）
- 许可证：GNU GPL v3.0（`licenses/Rapfi-GPL-3.0.txt`）
- 对应源码：`third_party/rapfi/`
- 修改：编译为 Android arm64-v8a PIE 可执行文件，静态链接 libc++，16 KB 页对齐（`-DNO_COMMAND_MODULES=ON`、`-DNO_MULTI_THREADING=ON`、`-DUSE_NEON=ON`、`-DANDROID_STL=c++_static`、`-Wl,-z,max-page-size=16384`）；配置调整为 `coord_conversion_mode = "none"`、`message_mode = "brief"`，仅启用 Freestyle NNUE 权重条目。

### 1.2 Rapfi 网络权重

- 文件：`app/src/main/assets/engine_fallback/model210901.bin`、`app/src/main/assets/engine_fallback/mix9svqfreestyle_bsmix.bin.lz4`
- 上游：<https://github.com/dhbloo/rapfi-networks>
- 许可证：CC0 1.0 Universal（`licenses/rapfi-networks-CC0.txt`）

### 1.3 PentaZen 0.4.18

- 文件：`app/src/main/jniLibs/arm64-v8a/libpentazen15.so`
- 上游：<https://github.com/sun-yuliang/PentaZen>（commit `ea2c584a53aaca84b1a86e7604cec5bffaa949e8`）
- 许可证：原作品 MIT（`licenses/PentaZen-MIT.txt`）；线程、内存与置换表等源自 Stockfish 的部分为 GNU GPL v3 或更高版本（`licenses/PentaZen-GPL-3.0.txt`）。
- 对应源码：`third_party/PentaZen/`（含 `bin/pattern_15f.h`、`bin/pattern_15s.h` 生成的 15×15 模式表）
- 修改：以上游源码编译为 Android arm64-v8a PIE、16 KB 页对齐版本，未改动棋局逻辑。仅打包 15×15 模式；上游可选 20 路模式与 15 路模式表存在已知兼容性问题，因此应用在其他尺寸/矩形下明确跳过并说明原因。

### 1.4 blupig-gomoku

- 文件：`app/src/main/jniLibs/arm64-v8a/libblupig.so`
- 上游：<https://github.com/yunzhu-li/blupig-gomoku>（commit `43e64d56ab40779b3f66d715777679aedb25284c`）
- 版权：Yunzhu Li and contributors
- 许可证：GNU GPL v3.0（`licenses/blupig-GPL-3.0.txt`）
- 对应源码：`third_party/blupig-gomoku/`
- 修改：编译为 Android arm64-v8a PIE、16 KB 页对齐版本，未改动棋局逻辑；仅支持 15–20 正方形棋盘，其他尺寸/矩形明确跳过。

### 1.5 llama.cpp

- 文件：`app/src/main/jniLibs/arm64-v8a/libllama-cli.so`
- 上游：<https://github.com/ggml-org/llama.cpp>（commit `2335c5adfb85b206ee86e72d1f9a94ebae9241e7`）
- 版权：Copyright (c) 2023–2026 The ggml authors
- 许可证：MIT License（`licenses/llama.cpp-MIT.txt`）
- 对应源码：`third_party/llama.cpp/`（构建说明见 `third_party/SOURCES.md`）
- 用法：仅打包命令行推理可执行文件（未内置网络 server），由应用作为本地子进程启动，使用本地 GGUF 权重与 CPU 线程；每次任务结束或主动卸载时退出并释放权重内存。提示词、棋局与输出不离开设备。

## 2. 本地语言模型（不随 APK/仓库分发）

三个 GGUF 权重均由用户在应用内主动点击下载，下载完成后校验精确大小与 SHA-256，再通过本地 `llama.cpp` 推理。应用不会上传棋局或提示词。

| 模型 | 文件 | 大小（字节） | SHA-256 | 来源与许可 |
|---|---|---:|---|---|
| Qwen2.5-1.5B-Instruct Q3_K_M | `qwen2.5-1.5b-instruct-q3_k_m.gguf` | 924,455,968 | `58cb5c05ecef48e82961f1a2be6544145ea26136f69dddda4bbbd092f0e4b993` | [Qwen/Qwen2.5-1.5B-Instruct-GGUF](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF)，Apache-2.0 |
| DeepSeek-R1-Distill-Qwen-1.5B Q3_K_M | `DeepSeek-R1-Distill-Qwen-1.5B-Q3_K_M.gguf` | 924,456,544 | `9631fc9350f681a4eef14e335a84868f33dd585c4854cd27a83cb202fa09cf8c` | [unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF](https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF)，模型卡标注 Apache-2.0 |
| MiniCPM4-0.5B-QAT (Int4) | `MiniCPM4-0.5B-QAT-Int4_gptq_aware_q4_0.gguf` | 265,307,040 | `fa4ad3f448355578ce5e4021204be319e5a3cb665fb173607f92bc139c96a290` | [openbmb/MiniCPM4-0.5B-QAT-Int4-GGUF](https://huggingface.co/openbmb/MiniCPM4-0.5B-QAT-Int4-GGUF)，Apache-2.0 |

更详细的仓库快照 revision 与说明见 [licenses/MODELS-NOTICE.txt](licenses/MODELS-NOTICE.txt)。DeepSeek-R1 蒸馏 GGUF 使用 Qwen2 架构基座，与 Qwen2.5-1.5B 共享部分架构血缘；项目将其作为独立审查模型使用，并在此明确披露该重叠。

## 3. UI、运行时与开发依赖

- **AndroidX / Jetpack Compose**：`core-ktx 1.15.0`、`appcompat 1.7.0`、`lifecycle-runtime-ktx 2.8.7`、`activity-compose 1.13.0`、`navigation-compose 2.10.2`、Compose BOM `2026.12.00`（`ui`、`foundation`、`material3`、`ui-test-junit4` 等）。Copyright The Android Open Source Project，Apache License 2.0（`licenses/Apache-2.0.txt`）。
- **Material Components for Android**：`material 1.12.0`。Copyright Google LLC，Apache License 2.0。
- **Kotlin / kotlinx.coroutines**：Kotlin 2.4.21 Compose 编译器插件与标准库、`kotlinx-coroutines-android 1.9.0`。Copyright JetBrains s.r.o. and contributors，Apache License 2.0。
- **AndroidLiquidGlass / Backdrop 2.0.2 与 Shapes 1.2.1**：本地 AAR `app/libs/backdrop-android-2.0.2.aar`、`app/libs/shapes-android-1.2.1.aar`；上游 <https://github.com/Kyant0/AndroidLiquidGlass>，Copyright Kyant0 and contributors，Apache License 2.0（`licenses/LICENSE-AndroidLiquidGlass-Apache2.txt`）。提供 Backdrop 运行时着色玻璃材质、Shapes 几何以及 `com.kyant.backdrop.catalog` 下的官方液态组件（LiquidBottomTabs / LiquidButton / LiquidSlider / LiquidToggle 等）。
- **Haze 2.3.0（含 haze-glass）**：`dev.chrisbanes.haze:haze:2.3.0`、`dev.chrisbanes.haze:haze-glass:2.3.0`；上游 <https://github.com/chrisbanes/haze>，Copyright Chris Banes，Apache License 2.0（`licenses/Apache-2.0.txt`）。
- **open-motion（Codex Ultra 滑轨参考）**：上游 <https://github.com/yogupro/open-motion>，Copyright 2026 杭州智慧力量科技有限公司，MIT License（`licenses/LICENSE-open-motion-MIT.txt`）。本项目的五档滑轨视觉与连续拖动/吸附交互参考其设计，并以原生 Compose Canvas 重写于 `app/src/main/java/com/papergomoku/v3/liquid/LiquidCodex.kt`，未引入 WebView。
- **测试依赖（不随 APK 分发）**：JUnit 4.13.2、Robolectric 4.14.1、AndroidX Compose UI Test，遵循各自上游许可证。

## 4. 应用内许可页面

`app/src/main/assets/licenses/` 中的 `THIRD_PARTY_NOTICES.txt` 与根目录 `licenses/THIRD_PARTY_NOTICES.txt` 是应用内展示与随包分发的纯文本版本；与 Markdown 版本存在表述差异时，以对应许可证全文为准。
