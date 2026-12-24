package com.papergomoku.v3.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.pm.PackageInfoCompat
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.service.BenchmarkStore
import com.papergomoku.service.LlmBenchmarkStore
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import com.papergomoku.system.SystemSnapshot
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.models.ModelsController
import java.io.File
import java.util.Locale

/** 设置页危险操作统一类型；实际清除必须经 Shell 玻璃弹层二次确认后调用 [SettingsController.performClear]。 */
enum class SettingsClearKind(val title: String, val subtitle: String) {
    CLEAR_GAME("清除当前棋局", "二次确认 · 只清除保存的当前棋局"),
    CLEAR_PARTIAL_MODELS("清除未完成下载缓存", "二次确认 · 只删除 .part 临时文件"),
    CLEAR_BENCHMARKS("清除实测记录", "二次确认 · 只清除历史实测记录"),
    CLEAR_CACHE("清除应用临时缓存", "二次确认 · 只清除 cacheDir 临时文件"),
    SWITCH_TO_AUTO("切换为全自动代脑", "需清空棋局并重新选择执棋方"),
}

data class SettingsUiState(
    val rev: Int = 0,
    val autoResourceMode: Boolean = true,
    val tier: AnalysisTier = AnalysisTier.STANDARD,
    val analyzeColor: Int = GameState.BLACK,
    val entryColor: Int = GameState.BLACK,
    val verifierStates: Map<String, Boolean> = emptyMap(),
    val modelEnabledStates: Map<String, Boolean> = emptyMap(),
    val engineBenchCount: Int = 0,
    val llmBenchCount: Int = 0,
    val engineBenchAt: Long = 0L,
    val llmBenchAt: Long = 0L,
    val modelReadyCount: Int = 0,
    val modelPartialCount: Int = 0,
    val modelBytes: Long = 0L,
    val partialBytes: Long = 0L,
    val engineBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val prefsBytes: Long = 0L,
    val savedCols: Int = GameState.DEFAULT_SIZE,
    val savedRows: Int = GameState.DEFAULT_SIZE,
    val savedStones: Int = 0,
    val savedMyColor: Int = 0,
    val savedProMode: Boolean = false,
    val savedStrength: Strength = Strength.STRONGEST,
    val resourceSnapshot: SystemSnapshot? = null,
    val verifierGate: SystemMonitor.LlmGate? = null,
    val llmGate: SystemMonitor.LlmGate? = null,
    val suggestedThreads: Int = 2,
    val appVersionName: String = "3.0.0-m5",
    val appVersionCode: Long = 8L,
    val noticeText: String? = null,
    val noticeIsError: Boolean = false,
    val noticeSeq: Int = 0,
)

/**
 * M5 设置页状态与真实操作编排。
 *
 * 不新增任何偏好 key、不改变原有存储格式：外观偏好仍由 Shell 通过 PaperUiPreferences 读写；
 * 本控制器读写既有 paper_gomoku_v2 / paper_gomoku，并通过既有控制器公开方法让设置即时生效。
 * 数据清理只删除明确列出的缓存/记录，不触碰已校验模型文件、Rapfi 引擎资源与当前设置。
 */
class SettingsController(
    context: Context,
    private val matchController: MatchController? = null,
    private val analysisController: AnalysisController? = null,
    private val modelsController: ModelsController? = null,
) {
    private val appContext = context.applicationContext
    private val proSettings = ProSettings(appContext)
    private val modelManager = ModelDownloadManager(appContext)
    private val versionInfo: Pair<String, Long> = readAppVersion()

    private var noticeText: String? = null
    private var noticeIsError: Boolean = false
    private var noticeSeq: Int = 0
    private var uiRev: Int = 0

    var ui by mutableStateOf(SettingsUiState())
        private set

    init {
        refresh()
    }

    /** 重新读取偏好、控制器状态、目录占用与真实系统资源；不产生任何假状态。 */
    fun refresh() {
        uiRev++
        ui = buildUi()
    }

    fun notify(message: String, error: Boolean = false) {
        postNotice(message, error)
        refresh()
    }

    private fun postNotice(message: String, error: Boolean = false) {
        noticeText = message
        noticeIsError = error
        noticeSeq++
    }

    // ------------------------------------------------------------------ 对局与规则

    fun setProModeRequested(): Boolean {
        if (analysisController?.isBusy() == true) {
            postNotice("分析页有任务进行中，请先停止分析再切换模式", true)
            refresh()
            return false
        }
        if (matchController?.ui?.proMode != true) {
            matchController?.switchToProMode()
        }
        postNotice("已切换为专业分析模式（保留当前棋子）", false)
        refresh()
        return true
    }

    fun needsAutoSwitchConfirm(): Boolean {
        val m = matchController ?: return false
        return m.ui.proMode && m.ui.stoneCount > 0
    }

    /** 请求切回全自动：有棋子时通过 onNeedConfirm 拉起二次确认；无棋子直接生效。 */
    fun requestAutoMode(onNeedConfirm: () -> Unit) {
        val m = matchController
        if (m == null) {
            postNotice("当前没有可切换的对局", true)
            refresh()
            return
        }
        if (!m.ui.proMode) {
            postNotice("当前已是全自动代脑模式", false)
            refresh()
            return
        }
        if (analysisController?.isBusy() == true) {
            postNotice("分析页有任务进行中，请先停止分析再切换模式", true)
            refresh()
            return
        }
        if (m.ui.stoneCount > 0) {
            onNeedConfirm()
        } else {
            applyAutoMode()
        }
    }

    fun confirmAutoModeSwitch() {
        applyAutoMode()
    }

    private fun applyAutoMode() {
        val stones = matchController?.ui?.stoneCount ?: 0
        matchController?.enterAutoMode(clearExisting = true)
        analysisController?.syncFromMatch()
        postNotice(
            if (stones > 0) "已切回全自动代脑并清空 $stones 手棋局；请在对局页重新选择 AI 执棋方"
            else "已切回全自动代脑；请在对局页选择 AI 执棋方",
            false,
        )
        refresh()
    }

    fun setStrength(strength: Strength) {
        val m = matchController
        if (m == null) {
            postNotice("当前没有可调整的对局控制器", true)
            refresh()
            return
        }
        if (m.ui.proMode) {
            postNotice("专业分析模式下不调整 AI 强度；切回全自动后可调", true)
            refresh()
            return
        }
        if (m.ui.strength == strength) return
        m.setStrength(strength)
        postNotice("AI 强度已调整：${strength.label}（${strength.timeMs / 1000.0}s 时间预算）", false)
        refresh()
    }

    // ------------------------------------------------------------------ AI 与分析

    fun setTier(tier: AnalysisTier) {
        if (analysisController?.isBusy() == true) {
            postNotice("分析进行中，请先停止分析再切换默认档位", true)
            refresh()
            return
        }
        // 五档档位是唯一来源：全自动代脑与专业分析都由 MatchController 统一读取同一档位预算。
        matchController?.setTier(tier)
        analysisController?.setTier(tier)
        proSettings.tier = tier
        postNotice("思考档位已设为 ${tier.label}（${tier.targetHint}），全自动应手与分析同步生效", false)
        refresh()
    }

    fun setAnalyzeColor(color: Int) {
        if (color != GameState.BLACK && color != GameState.WHITE) return
        if (analysisController?.isBusy() == true) {
            postNotice("分析进行中，请先停止分析再切换分析方", true)
            refresh()
            return
        }
        if (ui.analyzeColor == color) return
        if (matchController?.ui?.proMode == true) {
            matchController?.setAnalyzeColor(color)
        }
        analysisController?.setAnalyzingColor(color)
        proSettings.analyzeColor = color
        postNotice("专业分析默认分析方已设为${GameState.colorName(color)}；旧视角候选需重新分析", false)
        refresh()
    }

    fun setEntryColor(color: Int) {
        if (color != GameState.BLACK && color != GameState.WHITE) return
        if (ui.entryColor == color) return
        proSettings.entryColor = color
        if (matchController?.ui?.proMode == true) {
            matchController?.setEntryColor(color)
        }
        analysisController?.setEditColor(color)
        postNotice("专业分析默认录入颜色已设为${GameState.colorName(color)}", false)
        refresh()
    }

    // ------------------------------------------------------------------ 性能与资源

    fun setAutoResourceMode(enabled: Boolean) {
        if (proSettings.autoResourceMode == enabled) return
        proSettings.autoResourceMode = enabled
        modelsController?.refresh()
        postNotice(
            if (enabled) "已切换为自动资源调度：组件按真实内存/温度/省电门控决定是否运行"
            else "已切换为手动模式：可在下方单独启停 PentaZen、blupig 与三个语言模型",
            false,
        )
        refresh()
    }

    fun setVerifierEnabled(id: String, enabled: Boolean) {
        if (proSettings.autoResourceMode) {
            postNotice("自动资源调度下组件由系统门控决定；请先切换为手动模式", true)
            refresh()
            return
        }
        proSettings.setVerifierEnabled(id, enabled)
        postNotice("${verifierLabel(id)} 手动状态：${if (enabled) "已启用" else "已停用"}", false)
        refresh()
    }

    fun setModelEnabled(id: String, enabled: Boolean) {
        if (proSettings.autoResourceMode) {
            postNotice("自动资源调度下模型由档位与系统门控决定；请先切换为手动模式", true)
            refresh()
            return
        }
        proSettings.setModelEnabled(id, enabled)
        modelsController?.refresh()
        postNotice("${modelLabel(id)} 手动状态：${if (enabled) "已启用" else "已停用"}", false)
        refresh()
    }

    private fun verifierLabel(id: String): String = when (id) {
        ProAnalysisOrchestrator.PENTAZEN_ID -> "PentaZen"
        ProAnalysisOrchestrator.BLUPIG_ID -> "blupig"
        else -> id
    }

    private fun modelLabel(id: String): String = when (id) {
        ModelCatalog.QWEN_ID -> "Qwen2.5-1.5B"
        ModelCatalog.DEEPSEEK_ID -> "DeepSeek-R1-1.5B"
        ModelCatalog.MINICPM_ID -> "MiniCPM4-0.5B"
        else -> id
    }

    // ------------------------------------------------------------------ 数据与隐私（危险操作）

    /** 在拉起二次确认前检查动作是否可执行；返回 null 表示可以确认，否则返回拒绝原因。 */
    fun precheckClear(kind: SettingsClearKind): String? = when (kind) {
        SettingsClearKind.CLEAR_GAME -> when {
            matchController == null -> "当前没有可清除的棋局"
            analysisController?.isBusy() == true ||
                matchController.ui.autoBusy || matchController.ui.proBusy ->
                "对局或分析任务进行中，请先停止后再清除棋局"
            matchController.ui.stoneCount <= 0 -> "当前没有保存的棋局"
            else -> null
        }
        SettingsClearKind.CLEAR_PARTIAL_MODELS -> when {
            modelsController?.ui?.models?.any { it.downloading } == true ->
                "有模型正在下载，请先在模型页暂停或取消下载"
            ui.partialBytes <= 0L && ui.modelPartialCount == 0 -> "没有未完成的下载缓存（.part）"
            else -> null
        }
        SettingsClearKind.CLEAR_BENCHMARKS ->
            if (ui.engineBenchCount + ui.llmBenchCount == 0) "没有可清除的实测记录" else null
        SettingsClearKind.CLEAR_CACHE -> when {
            matchController?.ui?.engineDownloading == true ->
                "Rapfi 引擎资源正在下载，暂不能清除临时缓存"
            ui.cacheBytes <= 0L -> "应用临时缓存为空"
            else -> null
        }
        SettingsClearKind.SWITCH_TO_AUTO -> when {
            matchController?.ui?.proMode != true -> "当前已是全自动代脑模式"
            analysisController?.isBusy() == true -> "分析页有任务进行中，请先停止分析"
            else -> null
        }
    }

    /** 二次确认弹层点击确认后执行；所有失败均如实提示且不做部分删除。 */
    fun performClear(kind: SettingsClearKind): Boolean {
        val reason = precheckClear(kind)
        if (reason != null) {
            postNotice(reason, true)
            refresh()
            return false
        }
        return when (kind) {
            SettingsClearKind.CLEAR_GAME -> clearSavedGame()
            SettingsClearKind.CLEAR_PARTIAL_MODELS -> clearPartialModelCaches()
            SettingsClearKind.CLEAR_BENCHMARKS -> clearBenchmarkRecords()
            SettingsClearKind.CLEAR_CACHE -> clearTempCache()
            SettingsClearKind.SWITCH_TO_AUTO -> {
                applyAutoMode()
                true
            }
        }
    }

    private fun clearSavedGame(): Boolean {
        val m = matchController ?: return false
        val stones = m.ui.stoneCount
        val wasPro = m.ui.proMode
        if (wasPro) {
            m.confirmClearProBoard()
        } else {
            m.enterAutoMode(clearExisting = true)
        }
        analysisController?.syncFromMatch()
        postNotice(
            if (wasPro) "已清除当前保存棋局（$stones 手）；专业分析模式、分析方与档位保持不变"
            else "已清除当前保存棋局（$stones 手）与执棋方；保留棋盘尺寸与强度，请到对局页重新选择 AI 执棋方",
            false,
        )
        refresh()
        return true
    }

    private fun clearPartialModelCaches(): Boolean {
        var count = 0
        var bytes = 0L
        ModelCatalog.models.forEach { spec ->
            val part = modelManager.partFile(spec)
            if (part.isFile) {
                bytes += part.length()
                modelManager.deletePartial(spec)
                if (!part.exists()) count++
            }
        }
        modelsController?.refresh()
        postNotice("已清除 $count 个未完成下载缓存（${formatBytes(bytes)}）；已校验模型与设置未改动", false)
        refresh()
        return true
    }

    private fun clearBenchmarkRecords(): Boolean {
        val eng = BenchmarkStore.load(proSettings).size
        val llm = LlmBenchmarkStore.load(proSettings).size
        proSettings.clearBenchmarkRecords()
        modelsController?.reloadBenchmarkRecords()
        postNotice("已清除 $eng 条引擎实测记录与 $llm 条语言模型实测记录；模型、引擎与设置未改动", false)
        refresh()
        return true
    }

    private fun clearTempCache(): Boolean {
        val cacheDir = appContext.cacheDir
        val children = cacheDir.listFiles()?.toList().orEmpty()
        val bytes = children.sumOf { dirSize(it) }
        children.forEach { runCatching { it.deleteRecursively() } }
        postNotice("已清除应用临时缓存（${formatBytes(bytes)}）；已安装引擎、模型与设置未改动", false)
        refresh()
        return true
    }

    // ------------------------------------------------------------------ 状态构建

    private fun buildUi(): SettingsUiState {
        val prefsGame = appContext.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE)
        val savedState = GameState.deserialize(prefsGame.getString("game_state", null))
        val matchUi = matchController?.ui
        val cols = matchUi?.cols ?: savedState?.cols ?: GameState.DEFAULT_SIZE
        val rows = matchUi?.rows ?: savedState?.rows ?: GameState.DEFAULT_SIZE
        val stones = matchUi?.stoneCount ?: savedState?.history?.size ?: 0
        val strength = matchUi?.strength ?: savedState?.strength ?: Strength.STRONGEST
        val proMode = matchUi?.proMode ?: proSettings.proMode
        val myColor = matchUi?.myColor
            ?: prefsGame.getInt("my_color", 0).takeIf { it == GameState.BLACK || it == GameState.WHITE }
            ?: 0

        val readyCount = ModelCatalog.models.count { runCatching { modelManager.status(it) }.getOrNull() == com.papergomoku.llm.ModelStatus.READY }
        val parts = ModelCatalog.models.mapNotNull { spec ->
            modelManager.partFile(spec).takeIf { it.isFile }?.let { it.length() }
        }
        val partialBytes = parts.sum()
        val partialCount = parts.size
        val llmModelsDir = File(appContext.filesDir, "llm-models")
        val llmTotalBytes = dirSize(llmModelsDir)
        val modelBytes = (llmTotalBytes - partialBytes).coerceAtLeast(0L)
        val engineBytes = dirSize(runCatching { EngineAssets.engineDir(appContext) }.getOrNull())
        val cacheBytes = dirSize(appContext.cacheDir)
        val prefsDir = File(runCatching { appContext.applicationInfo.dataDir }.getOrNull() ?: appContext.filesDir.parent, "shared_prefs")
        val prefsBytes = childrenSize(prefsDir)

        val engineRecords = runCatching { BenchmarkStore.load(proSettings) }.getOrDefault(emptyList())
        val llmRecords = runCatching { LlmBenchmarkStore.load(proSettings) }.getOrDefault(emptyList())

        val snapshot = runCatching { SystemMonitor.snapshot(appContext) }.getOrNull()
        val verifierGate = snapshot?.let { runCatching { SystemMonitor.verifierGate(it) }.getOrNull() }
        val llmGate = snapshot?.let {
            runCatching { SystemMonitor.llmGate(it, proSettings.tier.label) }.getOrNull()
        }
        val threads = snapshot?.let { runCatching { SystemMonitor.suggestedThreads(it).coerceAtLeast(1) }.getOrNull() }
            ?: Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val verifierStates = mapOf(
            ProAnalysisOrchestrator.PENTAZEN_ID to proSettings.isVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID),
            ProAnalysisOrchestrator.BLUPIG_ID to proSettings.isVerifierEnabled(ProAnalysisOrchestrator.BLUPIG_ID),
        )
        val modelStates = ModelCatalog.models.associate { it.id to proSettings.isModelEnabled(it.id) }

        return SettingsUiState(
            rev = uiRev,
            autoResourceMode = proSettings.autoResourceMode,
            tier = proSettings.tier,
            analyzeColor = proSettings.analyzeColor,
            entryColor = proSettings.entryColor,
            verifierStates = verifierStates,
            modelEnabledStates = modelStates,
            engineBenchCount = engineRecords.size,
            llmBenchCount = llmRecords.size,
            engineBenchAt = proSettings.lastBenchmarkAt,
            llmBenchAt = proSettings.lastLlmBenchmarkAt,
            modelReadyCount = readyCount,
            modelPartialCount = partialCount,
            modelBytes = modelBytes,
            partialBytes = partialBytes,
            engineBytes = engineBytes,
            cacheBytes = cacheBytes,
            prefsBytes = prefsBytes,
            savedCols = cols,
            savedRows = rows,
            savedStones = stones,
            savedMyColor = myColor,
            savedProMode = proMode,
            savedStrength = strength,
            resourceSnapshot = snapshot,
            verifierGate = verifierGate,
            llmGate = llmGate,
            suggestedThreads = threads,
            appVersionName = versionInfo.first,
            appVersionCode = versionInfo.second,
            noticeText = noticeText,
            noticeIsError = noticeIsError,
            noticeSeq = noticeSeq,
        )
    }

    private fun readAppVersion(): Pair<String, Long> = runCatching {
        @Suppress("DEPRECATION")
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        val name = info.versionName?.takeIf { it.isNotBlank() } ?: "3.0.0-m5"
        val code = PackageInfoCompat.getLongVersionCode(info).takeIf { it > 0L } ?: 8L
        name to code
    }.getOrDefault("3.0.0-m5" to 8L)

    private fun dirSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        return runCatching {
            if (file.isFile) file.length()
            else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    private fun childrenSize(dir: File?): Long {
        if (dir == null || !dir.isDirectory) return 0L
        return runCatching {
            dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        }.getOrDefault(0L)
    }

    companion object {
        fun formatBytes(bytes: Long): String = when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }

        fun hasInMemoryAnalysis(): Boolean = ProStore.result != null || ProStore.coach != null || ProStore.review != null
    }
}