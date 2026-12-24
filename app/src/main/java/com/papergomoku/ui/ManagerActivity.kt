package com.papergomoku.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.papergomoku.R
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.PentaZenGroup
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.ModelDownloadProgress
import com.papergomoku.llm.ModelStatus
import com.papergomoku.service.BenchmarkStore
import com.papergomoku.service.EngineBenchmarkRunner
import com.papergomoku.service.EngineTestRecord
import com.papergomoku.service.LlmBenchmarkRunner
import com.papergomoku.service.LlmBenchmarkStore
import com.papergomoku.service.LlmTestRecord
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import com.papergomoku.system.SystemSnapshot
import com.papergomoku.ui.InsightUi.addFull
import com.papergomoku.ui.InsightUi.applySystemInsets
import com.papergomoku.ui.InsightUi.button
import com.papergomoku.ui.InsightUi.card
import com.papergomoku.ui.InsightUi.col
import com.papergomoku.ui.InsightUi.dp
import com.papergomoku.ui.InsightUi.header
import com.papergomoku.ui.InsightUi.label
import com.papergomoku.ui.InsightUi.screenRoot
import com.papergomoku.ui.InsightUi.scroll
import com.papergomoku.ui.InsightUi.sectionTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 引擎与模型管理页：
 *  - 自动/手动资源调度切换；手动停用验证引擎与语言模型（主力 Rapfi 固定启用，界面如实说明）；
 *  - 三引擎状态、版本、许可与固定局面初测排名（样本有限，标注为初测参考）；
 *  - 三个本地语言模型：下载进度/速度/剩余时间、暂停/继续断点续传、SHA-256 校验、删除缓存、删除模型、更新、两道固定题实测评分与排名；
 *  - 下载/校验/试跑/测试均在本机离线执行（下载除外），不上传数据。
 */
class ManagerActivity : AppCompatActivity() {
    private lateinit var scroll: ScrollView
    private lateinit var root: LinearLayout
    private lateinit var tvResource: TextView
    private lateinit var tvBenchmarkStatus: TextView
    private lateinit var benchmarkProgress: LinearProgressIndicator
    private lateinit var benchmarkResults: LinearLayout
    private lateinit var btnRunBenchmark: TextView
    private lateinit var modelManager: ModelDownloadManager
    private lateinit var settings: ProSettings
    private lateinit var llmRunner: LlamaCli

    private data class ModelRow(
        val status: TextView,
        val detail: TextView,
        val progress: LinearProgressIndicator,
        val btnPrimary: TextView,
        val btnDelete: TextView,
        val btnVerify: TextView,
        val btnTest: TextView,
        val btnEnable: TextView?,
        val progressWrap: View
    )

    private val modelRows = HashMap<String, ModelRow>()
    private val downloadJobs = HashMap<String, Job>()
    private val downloadMessages = HashMap<String, String>()
    private val progressMap = HashMap<String, ModelDownloadProgress>()
    private val testNotes = HashMap<String, String>()
    private val verifyNotes = HashMap<String, String>()
    private var benchmarkJob: Job? = null
    private var llmBenchJob: Job? = null
    private var testJobs = HashMap<String, Job>()
    private var tvLlmBenchStatus: TextView? = null
    private var btnRunLlmBench: TextView? = null
    private var llmBenchmarkResults: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = ProSettings(this)
        modelManager = ModelDownloadManager(this)
        llmRunner = LlamaCli(this)
        buildUi()
        refreshResource()
        refreshModelRows()
        renderBenchmark()
        renderLlmBenchmark()
        maybeAutoRunEngineBenchmark()
    }

    override fun onResume() {
        super.onResume()
        refreshResource()
        refreshModelRows()
        renderLlmBenchmark()
    }

    override fun onDestroy() {
        benchmarkJob?.cancel()
        llmBenchJob?.cancel()
        downloadJobs.values.forEach { it.cancel() }
        testJobs.values.forEach { it.cancel() }
        super.onDestroy()
    }

    private fun buildUi() {
        root = screenRoot()
        root.addView(header(
            "引擎与模型管理",
            "三引擎二进制随 APK 提供；本地语言模型需手动下载并校验 SHA-256 后完全离线运行。所有下载/测试数据仅保存在本机。"
        ))

        // ---- 资源调度 ----
        root.addView(sectionTitle("资源调度"))
        val resCard = card()
        tvResource = label("读取设备资源…", R.color.ink_soft, 12f)
        resCard.addView(tvResource)
        val btnAuto = button("", primary = false)
        btnAuto.setOnClickListener {
            settings.autoResourceMode = !settings.autoResourceMode
            refreshResource()
            renderModels()
            toast("已切换为：${if (settings.autoResourceMode) "自动资源调度" else "手动模式"}")
        }
        btnAuto.tag = "auto"
        resCard.addView(btnAuto, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        resCard.addView(label(
            "自动模式：根据可用内存、电池温度、省电模式与档位自动决定是否启用验证引擎/本地语言模型（内存过低、温度≥42°C 或省电时会跳过并说明）。\n手动模式：可手动启停 PentaZen、blupig 和三个语言模型；主力 Rapfi 因需要承担全尺寸矩形适配固定启用，不能关闭。",
            R.color.ink_faint, 11f
        ))
        root.addView(resCard)
        benchmarkRootRef = null

        // ---- 引擎状态 ----
        root.addView(sectionTitle("专业引擎（真实独立可执行文件）"))
        val rapfiReady = EngineAssets.hasValidAssets(this)
        val rapfiCard = card()
        rapfiCard.addView(label("Rapfi 0.44.01 · 主力引擎（固定启用）", R.color.ink, 14f, true))
        rapfiCard.addView(label(
            "状态：${if (rapfiReady) "离线资源已就绪（config.toml + 基础模型 + freestyle NNUE 权重）" else "离线资源未下载/未校验"}\n" +
                "适配：5–40 任意行列；两边均 ≤22 整盘精确承载并封禁填充格；任一边 >22 时拆为最多 4 个 22×22 重叠局部窗口分段近似。\n" +
                "协议事实：START 仅支持 5–22 正方形，RECTSTART 不支持。\n许可证：GNU GPL v3.0 · 源码见 third_party/rapfi/ 与交付文档。",
            R.color.ink_soft, 12f
        ))
        val btnRapfiStatus = button(if (rapfiReady) "Rapfi 资源已就绪" else "Rapfi 资源未下载（回主界面右上角下载）", primary = false)
        btnRapfiStatus.setOnClickListener { refreshResource() }
        rapfiCard.addView(btnRapfiStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        root.addView(rapfiCard)

        val pzReady = PentaZenGroup(this).binariesPresent(this)
        val pzEnabled = settings.isVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID)
        val pzCard = card()
        pzCard.addView(label("PentaZen 0.4.18 · 独立验证引擎", R.color.ink, 14f, true))
        pzCard.addView(label(
            "状态：${if (pzReady) "libpentazen15.so 已随 APK 提供" else "二进制缺失（请重新安装完整 APK）"}\n" +
                "兼容边界（源码 + 实测）：只支持 15×15 正方形，且必须是标准黑白交替并轮到分析方行棋；其他尺寸/矩形/非交替局面自动跳过并写明原因（上游 20 路开关的棋形表仍按 15 路生成，未采用会崩溃的构建）。\n" +
                "许可证：原创部分 MIT；Stockfish 衍生部分 GPL-3.0 · 源码见 third_party/PentaZen/。",
            R.color.ink_soft, 12f
        ))
        if (pzReady) {
            val btn = button(if (settings.autoResourceMode) "自动资源模式：由系统决定" else if (pzEnabled) "手动状态：已启用（点击停用）" else "手动状态：已停用（点击启用）")
            btn.isEnabled = !settings.autoResourceMode
            btn.alpha = if (settings.autoResourceMode) 0.55f else 1f
            btn.setOnClickListener {
                settings.setVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID, !settings.isVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID))
                recreate()
            }
            pzCard.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        root.addView(pzCard)

        val bpReady = File(applicationInfo.nativeLibraryDir, "libblupig.so").isFile
        val bpEnabled = settings.isVerifierEnabled(ProAnalysisOrchestrator.BLUPIG_ID)
        val bpCard = card()
        bpCard.addView(label("blupig-gomoku · 补充分析引擎", R.color.ink, 14f, true))
        bpCard.addView(label(
            "状态：${if (bpReady) "libblupig.so 已随 APK 提供" else "二进制缺失（请重新安装完整 APK）"}\n" +
                "兼容边界：仅支持 15–20 路正方形，支持任意黑白颜色分布（flag=1 映射为分析方，不要求交替）；空盘用 BEGIN 取天元。矩形/其他尺寸自动跳过。\n" +
                "许可证：GNU GPL v3.0 · 源码见 third_party/blupig-gomoku/。",
            R.color.ink_soft, 12f
        ))
        if (bpReady) {
            val btn = button(if (settings.autoResourceMode) "自动资源模式：由系统决定" else if (bpEnabled) "手动状态：已启用（点击停用）" else "手动状态：已停用（点击启用）")
            btn.isEnabled = !settings.autoResourceMode
            btn.alpha = if (settings.autoResourceMode) 0.55f else 1f
            btn.setOnClickListener {
                settings.setVerifierEnabled(ProAnalysisOrchestrator.BLUPIG_ID, !settings.isVerifierEnabled(ProAnalysisOrchestrator.BLUPIG_ID))
                recreate()
            }
            bpCard.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        root.addView(bpCard)

        // ---- 固定局面测试与排名 ----
        root.addView(sectionTitle("引擎自动测试与初测排名"))
        val benchCard = card()
        benchCard.addView(label("固定局面：15×15 立即成五 / 封堵成五 / 空盘应手；20×20 立即成五 / 封堵成五。随后执行 15×15 三引擎两两自对弈、20×20 Rapfi vs blupig 自对弈（均交换先后手各 1 局，每手 100ms、最多 24 手）；每个引擎只在自身兼容的棋盘上真实运行。", R.color.ink_soft, 12f))
        btnRunBenchmark = button("运行引擎测试（固定局面 + 自对弈）", primary = true)
        btnRunBenchmark.setOnClickListener { runBenchmark() }
        benchCard.addView(btnRunBenchmark, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        tvBenchmarkStatus = label("尚未运行", R.color.ink_faint, 12f)
        benchCard.addView(tvBenchmarkStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        benchmarkProgress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            trackThickness = dp(3)
            setIndicatorColor(col(R.color.accent))
            trackColor = col(R.color.ink_faint)
        }
        benchCard.addView(benchmarkProgress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        benchmarkResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        benchCard.addView(benchmarkResults, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        root.addView(benchCard)

        // ---- 语言模型 ----
        root.addView(sectionTitle("本地语言模型（GGUF · 本机 CPU llama.cpp · 完全离线）"))
        val note = card()
        note.addView(label(
            "三个模型为 Qwen2.5、DeepSeek-R1 蒸馏推理、MiniCPM4 三条不同模型/训练路线（DeepSeek 版使用 Qwen2 架构底座，但经独立推理蒸馏，定位为审查模型），均为 Apache-2.0；不塞进 APK，由你主动下载并校验 SHA-256。总大小约 ${ModelDownloadManager.formatMb(ModelCatalog.totalBytes)}；单模型均 <1GB。\n" +
                "作用：High 仅主力 Qwen2.5；Extra High / Ultra Max 依次运行 Qwen2.5 主力 → DeepSeek-R1 独立审查 → MiniCPM4 补充，并由数据约束器校验坐标/百分比/节点/深度输出。语言模型不负责五子棋落子计算。",
            R.color.ink_soft, 12f
        ))
        root.addView(note)
        for (spec in ModelCatalog.models) root.addView(buildModelCard(spec))

        // ---- 语言模型实测与排名（独立于棋力引擎） ----
        root.addView(sectionTitle("本地语言模型实测与排名（独立于棋力引擎）"))
        val llmBenchCard = card()
        llmBenchCard.addView(label(
            "真实在本机运行两道固定题（解释「活三」/ 只根据事实解释 H8），记录任务通过情况、数据约束器警告次数、真实 tok/s 与子进程峰值 RSS。下载完成会自动实测；也可手动重测。仅代表本机小样本任务，不是通用大模型排行榜。",
            R.color.ink_soft, 12f
        ))
        btnRunLlmBench = button("测试全部已就绪模型", primary = true)
        btnRunLlmBench?.setOnClickListener { runAllLlmBench() }
        llmBenchCard.addView(btnRunLlmBench, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        tvLlmBenchStatus = label("尚无已保存实测记录", R.color.ink_faint, 12f)
        llmBenchCard.addView(tvLlmBenchStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        llmBenchmarkResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        llmBenchCard.addView(llmBenchmarkResults, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        root.addView(llmBenchCard)

        // ---- 来源与许可 ----
        root.addView(sectionTitle("来源、版本与许可证"))
        val srcCard = card()
        srcCard.addView(label(
            "• Rapfi 0.44.01：https://github.com/dhbloo/rapfi（GNU GPL v3.0）\n" +
                "• PentaZen 0.4.18：https://github.com/sun-yuliang/PentaZen（原创 MIT + Stockfish 衍生 GPL-3.0）\n" +
                "• blupig-gomoku：https://github.com/yunzhu-li/blupig-gomoku（GNU GPL v3.0）\n" +
                "• llama.cpp：https://github.com/ggml-org/llama.cpp（MIT）\n" +
                "• Qwen2.5-1.5B-Instruct-GGUF：https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF（Apache-2.0）\n" +
                "• DeepSeek-R1-Distill-Qwen-1.5B-GGUF：https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF（Apache-2.0）\n" +
                "• MiniCPM4-0.5B-QAT-Int4-GGUF：https://huggingface.co/openbmb/MiniCPM4-0.5B-QAT-Int4-GGUF（Apache-2.0）\n" +
                "• AndroidX / Material Components（Apache-2.0）\n" +
                "完整许可证全文、模型文件 SHA-256 与对应第三方源码见 APK assets/licenses 与交付包 licenses/、third_party/。",
            R.color.ink_soft, 11f
        ))
        root.addView(srcCard)
        if (benchmarkRootRef == null) benchmarkRootRef = benchCard

        scroll = scroll(root)
        setContentView(scroll)
        applySystemInsets(scroll)
    }

    private var benchmarkRootRef: LinearLayout? = null

    private fun snapshot(): SystemSnapshot = SystemMonitor.snapshot(this)

    private fun refreshResource() {
        val snap = snapshot()
        val gateVer = SystemMonitor.verifierGate(snap)
        val gateLlm = SystemMonitor.llmGate(snap, settings.tier.label)
        val modeText = if (settings.autoResourceMode) "自动资源调度" else "手动模式"
        tvResource.text = "${snap.summary()}\n当前模式：$modeText · 默认档位：${settings.tier.label}\n验证引擎门控：${if (gateVer.allowed) "允许" else "跳过（${gateVer.reason}）"}\n语言模型门控（当前档位）：${if (gateLlm.allowed) "允许" else "跳过（${gateLlm.reason}）"}"
        val autoBtn = root.findViewWithTag<TextView>("auto")
        if (autoBtn != null) {
            autoBtn.text = if (settings.autoResourceMode) "自动资源调度：开（点击切换手动）" else "手动资源模式（点击切换自动）"
        }
    }

    private fun buildModelCard(spec: LocalModelSpec): LinearLayout {
        val card = card()
        card.addView(label("${spec.displayName} · ${spec.role}", R.color.ink, 14f, true))
        card.addView(label(
            "系列：${spec.family}\n版本：${spec.version} · 量化：${spec.quant} · 大小：${ModelDownloadManager.formatMb(spec.sizeBytes)}\n" +
                "许可证：${spec.license}\n来源：${spec.sourceUrl}\n文件：${spec.fileName}\nSHA-256：${spec.sha256}",
            R.color.ink_faint, 11f
        ))
        val status = label("", R.color.ink_soft, 12f, true)
        card.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val progress = LinearProgressIndicator(this).apply {
            max = 100
            isIndeterminate = false
            visibility = View.GONE
            trackThickness = dp(5)
            setIndicatorColor(col(R.color.accent))
            trackColor = col(R.color.paper_line)
        }
        card.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val detail = label("", R.color.ink_faint, 11f)
        card.addView(detail)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnPrimary = button("下载", primary = true)
        val btnDelete = button("删除")
        val btnVerify = button("校验 SHA-256")
        val btnTest = button("实测评分")
        row1.addView(btnPrimary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        row1.addView(btnDelete, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        row1.addView(btnVerify, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        row1.addView(btnTest, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        card.addView(row1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val btnEnable: TextView? = if (settings.autoResourceMode) {
            val tv = label("自动资源模式：模型就绪且资源允许时按档位自动参与", R.color.ink_faint, 11f)
            card.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            null
        } else {
            val tv = button("")
            tv.setOnClickListener {
                settings.setModelEnabled(spec.id, !settings.isModelEnabled(spec.id))
                renderModels()
            }
            card.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            tv
        }
        val views = ModelRow(status, detail, progress, btnPrimary, btnDelete, btnVerify, btnTest, btnEnable, progress)
        modelRows[spec.id] = views

        btnPrimary.setOnClickListener { onPrimaryAction(spec) }
        btnDelete.setOnClickListener { confirmDelete(spec) }
        btnVerify.setOnClickListener { verifyModel(spec) }
        btnTest.setOnClickListener { testInference(spec) }
        updateModelRow(spec)
        return card
    }

    private fun onPrimaryAction(spec: LocalModelSpec) {
        val job = downloadJobs[spec.id]
        if (job?.isActive == true) {
            downloadMessages[spec.id] = "正在暂停（保留 .part 断点）…"
            job.cancel()
            updateModelRow(spec)
            return
        }
        startDownload(spec)
    }

    private fun startDownload(spec: LocalModelSpec) {
        downloadMessages[spec.id] = "正在连接下载源（优先 HuggingFace，失败自动切 hf-mirror）…"
        progressMap.remove(spec.id)
        updateModelRow(spec)
        val job = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    modelManager.download(
                        spec = spec,
                        onProgress = { p ->
                            progressMap[spec.id] = p
                            runOnUiThread { updateModelRow(spec) }
                        },
                        isCancelled = { !isActive }
                    )
                }
                downloadMessages.remove(spec.id)
                progressMap.remove(spec.id)
                updateModelRow(spec)
                toast("${spec.displayName} 下载完成并通过 SHA-256 校验，可离线使用；开始自动实测")
                runLlmTest(spec, auto = true)
            } catch (e: CancellationException) {
                downloadMessages[spec.id] = "已暂停：已保留 .part 断点，可点「继续下载」续传"
                updateModelRow(spec)
            } catch (e: Exception) {
                downloadMessages[spec.id] = "下载/更新失败：${e.message ?: "网络错误"}（旧模型/断点已保留，不破坏已有可用模型）"
                updateModelRow(spec)
            } finally {
                val self = currentCoroutineContext()[Job]
                if (downloadJobs[spec.id] === self) downloadJobs.remove(spec.id)
                updateModelRow(spec)
            }
        }
        downloadJobs[spec.id] = job
    }

    private fun confirmDelete(spec: LocalModelSpec) {
        val status = modelManager.status(spec)
        val hasModel = status == ModelStatus.READY || status == ModelStatus.CORRUPT
        val title = if (hasModel) "删除本地模型" else "删除下载缓存"
        val msg = if (hasModel) "将删除 ${spec.displayName}（${ModelDownloadManager.formatMb(spec.sizeBytes)}）及校验记录，之后需要重新下载。是否继续？"
        else "将删除 ${spec.displayName} 的未完成下载缓存（.part），是否继续？"
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("删除") { _, _ ->
                downloadJobs.remove(spec.id)?.cancel()
                testJobs.remove(spec.id)?.cancel()
                if (hasModel) modelManager.deleteModel(spec) else modelManager.deletePartial(spec)
                downloadMessages.remove(spec.id)
                progressMap.remove(spec.id)
                verifyNotes.remove(spec.id)
                testNotes.remove(spec.id)
                updateModelRow(spec)
                toast("已删除")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun verifyModel(spec: LocalModelSpec) {
        if (modelManager.status(spec) == ModelStatus.NOT_DOWNLOADED) {
            toast("模型尚未下载")
            return
        }
        verifyNotes[spec.id] = "正在重新计算 SHA-256（大文件可能需要数秒）…"
        updateModelRow(spec)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { modelManager.verifyFull(spec) }
            verifyNotes[spec.id] = if (ok) "SHA-256 校验通过，文件完整且版本匹配" else "SHA-256/大小校验失败：文件损坏或版本不匹配，请删除后重新下载"
            updateModelRow(spec)
        }
    }

    private fun testInference(spec: LocalModelSpec) {
        runLlmTest(spec, auto = false)
    }

    private fun runLlmTest(spec: LocalModelSpec, auto: Boolean) {
        if (testJobs[spec.id]?.isActive == true) {
            if (!auto) toast("该模型正在实测")
            return
        }
        if (!modelManager.isReady(spec)) {
            if (!auto) toast("模型未就绪")
            return
        }
        if (!llmRunner.binaryAvailable()) {
            testNotes[spec.id] = "实测失败：libllama-cli.so 缺失，请安装完整 APK"
            updateModelRow(spec)
            return
        }
        testNotes[spec.id] = if (auto) "下载完成，正在自动执行两道固定题实测…" else "正在进行两道固定题实测（真实 CPU 推理）…"
        updateModelRow(spec)
        val job = lifecycleScope.launch {
            try {
                val rec = performLlmTest(spec) { msg ->
                    runOnUiThread {
                        testNotes[spec.id] = msg
                        tvLlmBenchStatus?.text = msg
                        updateModelRow(spec)
                    }
                }
                testNotes[spec.id] = "实测完成：${rec.summaryLine()}\n${rec.excerpt}"
                tvLlmBenchStatus?.text = "${rec.modelName} 实测完成：通过 ${rec.passedTasks}/${rec.totalTasks}，已更新下方排名"
                if (!auto) toast("${spec.displayName} 实测完成")
            } catch (e: CancellationException) {
                testNotes[spec.id] = "实测已取消"
            } catch (e: Exception) {
                testNotes[spec.id] = "实测失败：${e.message ?: "未知错误"}"
            } finally {
                testJobs.remove(spec.id)
                updateModelRow(spec)
                renderLlmBenchmark()
            }
        }
        testJobs[spec.id] = job
    }

    private suspend fun performLlmTest(spec: LocalModelSpec, onProgress: (String) -> Unit): LlmTestRecord {
        val threads = SystemMonitor.suggestedThreads(snapshot()).coerceAtLeast(1)
        val runner = LlmBenchmarkRunner(llmRunner, modelManager)
        val rec = runner.test(spec, threads, onProgress)
        val old = LlmBenchmarkStore.load(settings).filterNot { it.modelId == spec.id }
        LlmBenchmarkStore.save(settings, old + rec)
        return rec
    }

    private fun runAllLlmBench() {
        if (llmBenchJob?.isActive == true) {
            toast("正在依次测试所有已就绪模型")
            return
        }
        val ready = ModelCatalog.models.filter { modelManager.isReady(it) }
        if (ready.isEmpty()) {
            toast("没有已下载并通过校验的模型")
            return
        }
        if (!llmRunner.binaryAvailable()) {
            tvLlmBenchStatus?.text = "无法实测：libllama-cli.so 缺失，请安装完整 APK"
            return
        }
        btnRunLlmBench?.alpha = 0.6f
        llmBenchJob = lifecycleScope.launch {
            try {
                for ((i, spec) in ready.withIndex()) {
                    if (testJobs[spec.id]?.isActive == true) continue
                    val label = "依次实测 ${i + 1}/${ready.size}：${spec.displayName}"
                    tvLlmBenchStatus?.text = label
                    testNotes[spec.id] = "$label …"
                    updateModelRow(spec)
                    val rec = performLlmTest(spec) { msg ->
                        runOnUiThread {
                            testNotes[spec.id] = msg
                            tvLlmBenchStatus?.text = "$label — $msg"
                            updateModelRow(spec)
                        }
                    }
                    testNotes[spec.id] = "实测完成：${rec.summaryLine()}\n${rec.excerpt}"
                    updateModelRow(spec)
                    renderLlmBenchmark()
                }
                tvLlmBenchStatus?.text = "全部已就绪模型实测完成，已更新排名"
            } catch (e: CancellationException) {
                tvLlmBenchStatus?.text = "批量实测已取消（已完成的结果已保留）"
            } catch (e: Exception) {
                tvLlmBenchStatus?.text = "批量实测中断：${e.message ?: "未知错误"}"
            } finally {
                llmBenchJob = null
                btnRunLlmBench?.alpha = 1f
                renderLlmBenchmark()
            }
        }
    }

    private fun renderLlmBenchmark() {
        val box = llmBenchmarkResults ?: return
        box.removeAllViews()
        val records = LlmBenchmarkStore.load(settings)
        if (records.isEmpty()) {
            box.addView(label("尚无实测记录。下载模型完成后会自动实测；也可点「测试全部已就绪模型」。", R.color.ink_faint, 12f))
            return
        }
        val sorted = records.sortedWith(
            compareByDescending<LlmTestRecord> { it.score }
                .thenByDescending { it.tokensPerSec ?: -1.0 }
                .thenBy { it.avgMs }
                .thenBy { it.modelName }
        )
        box.addView(label(
            "模型实测参考排名（仅两道固定题、每模型 1 次实测的小样本结果，只反映本机任务表现，不构成通用模型排行）：",
            R.color.ink_soft, 11f, true
        ))
        sorted.forEachIndexed { index, r ->
            box.addView(label(
                "${index + 1}. ${r.modelName} — 通过 ${r.passedTasks}/${r.totalTasks} · 实测分 ${String.format(Locale.US, "%.2f", r.score)}\n" +
                    "   ${r.summaryLine()}\n" +
                    "   输出节选：${r.excerpt.replace('\n', ' ').take(150)}",
                if (index == 0) R.color.accent_dark else R.color.ink_soft, 12f, index == 0
            ))
        }
        box.addView(label(
            "评分规则：术语/中文表达 1 分 + 结构化/防幻觉 1 分 − 每次数据约束器警告 0.25 分；同分按真实 tok/s 高者优先。未下载或未实测模型不参与排名。语言模型排名不与棋力引擎混合。",
            R.color.ink_faint, 10f
        ))
    }

    private fun maybeAutoRunEngineBenchmark() {
        if (BenchmarkStore.load(settings).isNotEmpty()) return
        val realBinary = File(applicationInfo.nativeLibraryDir, "librapfi.so").isFile
        if (!realBinary || !EngineAssets.hasValidAssets(this)) return
        window.decorView.post {
            if (!isFinishing && !isDestroyed && benchmarkJob?.isActive != true && BenchmarkStore.load(settings).isEmpty()) {
                tvBenchmarkStatus.text = "首次进入管理页：自动执行一次真实引擎初测（固定局面 + 自对弈）…"
                runBenchmark()
            }
        }
    }

    private fun refreshModelRows() {
        for (spec in ModelCatalog.models) updateModelRow(spec)
        for (id in modelManagerDirFiles()) { /* placeholder to keep directory touch simple */ }
    }

    private fun modelManagerDirFiles(): List<String> = emptyList()

    private fun updateModelRow(spec: LocalModelSpec) {
        val row = modelRows[spec.id] ?: return
        val status = modelManager.status(spec)
        val jobActive = downloadJobs[spec.id]?.isActive == true
        val statusText = when {
            jobActive -> "下载/更新中…"
            downloadMessages.containsKey(spec.id) -> "处理中/已暂停/失败（见下方说明）"
            status == ModelStatus.READY -> "已就绪：文件大小与版本记录匹配，可离线使用"
            status == ModelStatus.PARTIAL -> "已暂停/未完成：存在可续传缓存 ${modelManager.partsDescription(spec)}"
            status == ModelStatus.CORRUPT -> "文件损坏或版本不匹配：需删除后重新下载"
            else -> "未下载"
        }
        row.status.text = statusText
        row.status.setTextColor(col(when {
            jobActive -> R.color.accent_dark
            status == ModelStatus.READY && !downloadMessages.containsKey(spec.id) -> R.color.success
            status == ModelStatus.CORRUPT -> R.color.danger
            downloadMessages.containsKey(spec.id) -> R.color.status_warn_text
            else -> R.color.ink_soft
        }))
        val detail = StringBuilder()
        val activeMsg = downloadMessages[spec.id]
        if (activeMsg != null) detail.append(activeMsg).append("\n")
        val p = progressMap[spec.id]
        if (jobActive && p != null) {
            detail.append("${p.percent}% · ${ModelDownloadManager.formatMb(p.downloaded)} / ${ModelDownloadManager.formatMb(p.total)}")
            if (p.speedBytesPerSec > 0) detail.append(" · ${ModelDownloadManager.formatMb(p.speedBytesPerSec)}/s")
            if (p.etaSeconds > 0) detail.append(" · 约剩 ${p.etaSeconds}s")
            detail.append("\n")
        }
        verifyNotes[spec.id]?.let { detail.append(it).append("\n") }
        testNotes[spec.id]?.let { detail.append(it).append("\n") }
        modelManager.lastInference(spec.id)?.let { (ms, at, tps) ->
            detail.append("上次推理记录：${ms}ms" + (tps?.let { String.format(Locale.US, " · %.1f tokens/s", it) } ?: "") +
                " · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))}\n")
        }
        if (detail.isEmpty() && status == ModelStatus.READY) detail.append("已通过下载时 SHA-256 校验；可点「校验 SHA-256」再次完整校验，或「试跑推理」实测本机 CPU 速度与内存占用。\n")
        if (detail.isEmpty() && status == ModelStatus.NOT_DOWNLOADED) detail.append("支持断点续传与双源回退（HuggingFace / hf-mirror）；更新时先下载到 .part，校验通过才替换旧模型。\n")
        row.detail.text = detail.toString().trim()
        row.progressWrap.visibility = if (jobActive) View.VISIBLE else View.GONE
        row.progress.visibility = if (jobActive) View.VISIBLE else View.GONE
        if (jobActive) {
            if (p != null) {
                row.progress.isIndeterminate = false
                row.progress.setProgressCompat(p.percent, true)
            } else {
                row.progress.isIndeterminate = true
            }
            row.btnPrimary.text = "暂停"
            row.btnDelete.visibility = View.GONE
            row.btnVerify.visibility = View.GONE
            row.btnTest.visibility = View.GONE
        } else {
            row.btnPrimary.text = when (status) {
                ModelStatus.READY -> "重新下载 / 更新"
                ModelStatus.PARTIAL -> "继续下载"
                ModelStatus.CORRUPT -> "重新下载"
                else -> "下载"
            }
            row.btnDelete.visibility = if (status == ModelStatus.NOT_DOWNLOADED) View.GONE else View.VISIBLE
            row.btnDelete.text = if (status == ModelStatus.READY || status == ModelStatus.CORRUPT) "删除模型" else "删除缓存"
            row.btnVerify.visibility = if (status == ModelStatus.READY || status == ModelStatus.CORRUPT) View.VISIBLE else View.GONE
            row.btnTest.visibility = if (status == ModelStatus.READY) View.VISIBLE else View.GONE
        }
        row.btnEnable?.let { btn ->
            val enabled = settings.isModelEnabled(spec.id)
            btn.text = if (enabled) "手动状态：已启用（点击停用）" else "手动状态：已停用（点击启用）"
        }
    }

    private fun runBenchmark() {
        if (benchmarkJob?.isActive == true) return
        btnRunBenchmark.alpha = 0.6f
        benchmarkProgress.visibility = View.VISIBLE
        tvBenchmarkStatus.text = "正在运行固定局面 + 自对弈初测…"
        val runner = EngineBenchmarkRunner(applicationContext)
        benchmarkJob = lifecycleScope.launch {
            try {
                val records = runner.run { msg ->
                    runOnUiThread { if (!isFinishing) tvBenchmarkStatus.text = msg }
                }
                BenchmarkStore.save(settings, records)
                val valid = records.sumOf { it.total }
                tvBenchmarkStatus.text = "测试完成：${records.size} 条记录，固定局面有效结果 $valid 个，自对弈 ${records.sumOf { it.selfPlayGames } / 2} 局；已保存并更新下方初测排名。"
                renderBenchmark()
            } catch (e: CancellationException) {
                tvBenchmarkStatus.text = "测试已取消（未保存本次结果）"
            } catch (e: Exception) {
                tvBenchmarkStatus.text = "测试失败：${e.message ?: "未知错误"}"
            } finally {
                benchmarkJob = null
                btnRunBenchmark.alpha = 1f
                benchmarkProgress.visibility = View.GONE
            }
        }
    }

    private fun renderBenchmark() {
        benchmarkResults.removeAllViews()
        val records = BenchmarkStore.load(settings)
        if (records.isEmpty()) {
            benchmarkResults.addView(label("尚无测试结果。点「运行引擎测试」生成真实固定局面与自对弈结果；首次在真机进入本页会自动执行一次。", R.color.ink_faint, 12f))
            tvBenchmarkStatus.text = "尚未运行"
            return
        }
        val at = settings.lastBenchmarkAt
        if (at > 0) {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(at))
            benchmarkResults.addView(label("上次测试：$time", R.color.ink_faint, 11f))
        }
        data class RankRow(
            val name: String, val version: String,
            val passed: Int, val total: Int, val avgMs: Long,
            val wins: Int, val losses: Int, val draws: Int, val selfGames: Int,
            val note: String
        ) {
            val fixedRate: Double? get() = if (total > 0) passed.toDouble() / total else null
            val selfRate: Double? get() = if (selfGames > 0) wins.toDouble() / selfGames else null
            val sampleCount: Int get() = total + selfGames
            val score: Double get() {
                val f = fixedRate
                val s = selfRate
                return when {
                    f != null && s != null -> f * 0.6 + s * 0.4
                    f != null -> f
                    s != null -> s
                    else -> -1.0
                }
            }
        }
        val grouped = records.groupBy { it.engineId }.map { (_, list) ->
            val total = list.sumOf { it.total }
            val passed = list.sumOf { it.passed }
            val avg = if (total > 0) list.sumOf { it.avgMs * it.total } / total else 0L
            val wins = list.sumOf { it.wins }
            val losses = list.sumOf { it.losses }
            val draws = list.sumOf { it.draws }
            val games = list.sumOf { it.selfPlayGames }
            val notes = list.filter { it.note.isNotBlank() && it.note != "固定局面全部通过" }.joinToString("；") { "${it.boardSize}: ${it.note}" }.take(260)
            RankRow(list.first().engineName, list.first().engineVersion, passed, total, avg, wins, losses, draws, games, notes.ifBlank { "固定局面全部通过" })
        }.sortedWith(
            compareByDescending<RankRow> { it.score }
                .thenBy { if (it.avgMs > 0) it.avgMs else Long.MAX_VALUE }
                .thenBy { it.name }
        )
        val minSamples = grouped.minOfOrNull { it.sampleCount } ?: 0
        val maxSamples = grouped.maxOfOrNull { it.sampleCount } ?: 0
        val sufficient = minSamples >= 6
        benchmarkResults.addView(label(
            "引擎初测参考排名（真实固定局面 60% + 交换先后手自对弈 40%；样本合计 $minSamples–$maxSamples 个，${if (sufficient) "达到 6 样本底线但仍属小样本初测" else "低于 6 样本底线，仅列成绩不宣称第一名"}）：",
            R.color.ink_soft, 11f, true
        ))
        grouped.forEachIndexed { index, g ->
            val acc = if (g.total > 0) String.format(Locale.US, "%.0f%%", g.passed * 100.0 / g.total) else "无"
            val selfRate = if (g.selfGames > 0) String.format(Locale.US, "%.0f%%", g.wins * 100.0 / g.selfGames) else "无"
            val heading = if (index == 0 && sufficient) "#1" else "${index + 1}."
            val line = "$heading ${g.name} ${g.version} — 固定 ${g.passed}/${g.total}（$acc）· 自对弈 ${g.wins}胜${g.losses}负${g.draws}和（$selfRate，${g.selfGames}局）" +
                (if (g.avgMs > 0) " · 固定局面平均 ${g.avgMs}ms" else "") +
                " · 样本 ${g.sampleCount}${if (g.sampleCount < 6) "（不足）" else ""}\n   备注：${g.note}"
            benchmarkResults.addView(label(line, if (index == 0 && sufficient) R.color.accent_dark else R.color.ink, 12f, index == 0 && sufficient))
        }
        benchmarkResults.addView(label("明细：", R.color.ink_faint, 11f, true))
        for (r in records) {
            if (r.selfPlayGames > 0) {
                benchmarkResults.addView(label("• ${r.engineName} ${r.boardSize}：${r.wins}胜 ${r.losses}负 ${r.draws}和（${r.selfPlayGames}局） — ${r.note}", R.color.ink_soft, 11f))
            } else {
                val acc = if (r.total > 0) String.format(Locale.US, "%.0f%%", r.accuracy) else "无有效样本"
                benchmarkResults.addView(label("• ${r.engineName} ${r.boardSize}：${r.passed}/${r.total}（$acc）${if (r.avgMs > 0) "，平均 ${r.avgMs}ms" else ""} — ${r.note}", R.color.ink_soft, 11f))
            }
        }
        benchmarkResults.addView(label("排名规则：初测分 = 固定局面通过率 × 0.6 + 自对弈胜率 × 0.4；交换先后手各 1 局、每手 100ms、最多 24 手（截断记和）；不兼容引擎/棋盘明确跳过不记为失败。样本不足 6 个不高亮第一名；这是自动初测，不是长期权威棋力榜。", R.color.ink_faint, 10f))
    }

    private fun renderModels() {
        // 重建整个页面以更新手动/自动文字，但保留正在进行的下载状态
        val benchStatus = tvBenchmarkStatus?.text?.toString() ?: ""
        val scrollY = scroll?.scrollY ?: 0
        buildUi()
        refreshResource()
        refreshModelRows()
        renderBenchmark()
        renderLlmBenchmark()
        if (benchStatus.isNotBlank() && benchmarkJob?.isActive == true) tvBenchmarkStatus.text = benchStatus
        scroll.post { scroll.scrollTo(0, scrollY) }
    }

    private fun toast(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()
}
