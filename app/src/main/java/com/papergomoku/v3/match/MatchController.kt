package com.papergomoku.v3.match

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.ProProgress
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.Strength
import com.papergomoku.model.toAnalysisTier
import com.papergomoku.model.toLegacyStrength
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

enum class MessageTone { NEUTRAL, ACCENT, WARNING, DANGER }

/** 包装 V2 专业编排器的可注入接口：正式运行直接委托 ProAnalysisOrchestrator，不改变其实现。 */
internal interface ProAnalysisRunner {
    suspend fun analyze(
        state: GameState,
        tier: AnalysisTier,
        onProgress: (ProProgress) -> Unit,
        onPartial: (ProAnalysisResult) -> Unit,
    ): ProAnalysisResult
}

private class RealProAnalysisRunner(
    private val orchestrator: ProAnalysisOrchestrator,
) : ProAnalysisRunner {
    override suspend fun analyze(
        state: GameState,
        tier: AnalysisTier,
        onProgress: (ProProgress) -> Unit,
        onPartial: (ProAnalysisResult) -> Unit,
    ): ProAnalysisResult = orchestrator.analyze(state, tier, onProgress, onPartial)
}


data class MatchUiState(
    val rev: Int = 0,
    val cols: Int = 15,
    val rows: Int = 15,
    val stoneCount: Int = 0,
    val proMode: Boolean = false,
    val myColor: Int = 0,
    val manualBlackOpening: Boolean = false,
    val strength: Strength = Strength.STRONGEST,
    val engineReady: Boolean = false,
    val recommendation: Recommendation? = null,
    val winLine: List<Move>? = null,
    val autoBusy: Boolean = false,
    val autoProgressText: String? = null,
    val autoStartedAtMs: Long? = null,
    val summaryLine: String = "",
    val recommendationTitle: String = "",
    val recommendationMeta: String? = null,
    val resultText: String = "",
    val tone: MessageTone = MessageTone.NEUTRAL,
    val proAnalyzeColor: Int = GameState.BLACK,
    val proEntryColor: Int = GameState.BLACK,
    val proTier: AnalysisTier = AnalysisTier.STANDARD,
    val proBusy: Boolean = false,
    val proProgressStage: String = "",
    val proProgressDetail: String = "",
    val proStep: Int = 0,
    val proTotalSteps: Int = 0,
    val proResult: ProAnalysisResult? = null,
    val candidates: List<CandidateInfo> = emptyList(),
    val mustBlock: List<Pair<Int, Int>> = emptyList(),
    val dangerPoints: List<Pair<Int, Int>> = emptyList(),
    val liveReviewText: String = "",
    val noticeText: String? = null,
    val noticeSeq: Int = 0,
    val viewportResetSeq: Int = 0,
    val focusSeq: Int = 0,
    val focusTarget: Pair<Int, Int>? = null,
    val engineDownloading: Boolean = false,
    val engineDownloadPercent: Int = 0,
    val engineDownloadMessage: String = "",
    val engineDownloadError: String? = null,
)

/**
 * V3 对局页状态与业务编排。
 *
 * 只复用 V2 的业务组件（GameState / RapfiEngine / ProAnalysisOrchestrator / MoveEvaluator /
 * ProStore / ProSettings / EngineAssets），不重复实现引擎、规则或模型推理；
 * 持久化格式与 V2 共享（paper_gomoku），升级后原棋局与设置无损保留。
 */
class MatchController(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val proSettings = ProSettings(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var state: GameState
    private val engine: GomokuEngine

    private var proMode = false
    private var myColor = 0
    private var manualBlackOpening = false
    private var analyzeColor = GameState.BLACK
    private var entryColor = GameState.BLACK

    private var recommendation: Recommendation? = null
    private var proCandidates: List<CandidateInfo> = emptyList()
    private var proMustBlock: List<Pair<Int, Int>> = emptyList()
    private var proDangerPoints: List<Pair<Int, Int>> = emptyList()

    private var resultText = ""
    private var tone = MessageTone.NEUTRAL
    private var liveReviewText = ""

    private var autoJob: Job? = null
    private var autoRequestId = 0
    private var autoBusy = false
    private var autoProgressText: String? = null
    private var autoStartedAtMs: Long? = null

    private var proJob: Job? = null
    private var proRequestId = 0
    private var proBusy = false
    private var proProgressStage = ""
    private var proProgressDetail = ""
    private var proStep = 0
    private var proTotalSteps = 0

    private var liveReviewJob: Job? = null
    private var pendingAutoAfterInstall = false

    private var downloadJob: Job? = null
    private var downloadToken = 0
    private var engineDownloading = false
    private var engineDownloadPercent = 0
    private var engineDownloadMessage = ""
    private var engineDownloadError: String? = null

    private var noticeText: String? = null
    private var noticeSeq = 0
    private var viewportResetSeq = 0
    private var focusSeq = 0
    private var focusTarget: Pair<Int, Int>? = null

    private var sidePromptPending = false
    private var destroyed = false

    /** 棋盘视口保存到控制器内存，切换 Tab 后返回仍保持缩放/拖动；不参与 Compose 状态。 */
    var savedViewport: BoardViewport? = null

    var ui by mutableStateOf(MatchUiState())
        private set

    internal val gameState: GameState
        get() = state

    /** 供聊天读取当前真实棋盘的独立副本，不暴露可变内部状态。 */
    fun snapshotForChat(): GameState = state.copyState()

    init {
        val saved = GameState.deserialize(prefs.getString(KEY_STATE, null))
        state = saved ?: GameState()
        myColor = prefs.getInt(KEY_MY_COLOR, 0).takeIf { it == GameState.BLACK || it == GameState.WHITE } ?: 0
        proMode = proSettings.proMode
        manualBlackOpening = !proMode && myColor == GameState.BLACK && state.history.isEmpty() &&
            prefs.getBoolean(KEY_MANUAL_BLACK_OPENING, false)
        analyzeColor = proSettings.analyzeColor
        entryColor = proSettings.entryColor
        engine = engineFactory(appContext)
        if (proMode) {
            state.toMove = analyzeColor
            liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
            if (state.history.isEmpty()) {
                resultText = "已进入专业分析模式：自由录入黑白（上方切换分析方/录入颜色），点「开始分析」。"
            }
        }
        refreshBoardInternal()
        publish()
        if (!proMode) {
            if (manualBlackOpening) {
                showManualBlackOpening()
                publish()
            } else if (myColor == 0 || state.history.isEmpty()) {
                sidePromptPending = true
                resultText = "开局前先选择 AI 执棋方：AI 执黑可自动开局，也可由你指定黑棋首手；AI 执白则等待你录入对手黑棋。"
                tone = MessageTone.NEUTRAL
                publish()
            } else {
                resumeSavedGame()
            }
        }
    }

    // ------------------------------------------------------------ 会话生命周期

    fun consumeInitialSidePrompt(): Boolean {
        if (!sidePromptPending) return false
        sidePromptPending = false
        return true
    }

    fun onHostPause() {
        saveState()
    }

    /** 从 V2 完整页面返回后重新载入共享偏好，避免内存中的旧局面覆盖 V2 期间的变化。 */
    fun reloadFromPrefs() {
        if (destroyed) return
        cancelAutoAnalysis()
        cancelProJobs()
        state = GameState.deserialize(prefs.getString(KEY_STATE, null)) ?: GameState()
        myColor = prefs.getInt(KEY_MY_COLOR, 0).takeIf { it == GameState.BLACK || it == GameState.WHITE } ?: 0
        proMode = proSettings.proMode
        manualBlackOpening = !proMode && myColor == GameState.BLACK && state.history.isEmpty() &&
            prefs.getBoolean(KEY_MANUAL_BLACK_OPENING, false)
        analyzeColor = proSettings.analyzeColor
        entryColor = proSettings.entryColor
        recommendation = null
        clearProOverlayFields()
        liveReviewText = ""
        focusTarget = null
        savedViewport = null
        viewportResetSeq++
        resultText = ""
        tone = MessageTone.NEUTRAL
        proBusy = false
        if (proMode) {
            state.toMove = analyzeColor
            liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
            if (state.history.isEmpty()) {
                resultText = "已进入专业分析模式：自由录入黑白（上方切换分析方/录入颜色），点「开始分析」。"
            }
        }
        refreshBoardInternal()
        publish()
        if (!proMode) {
            if (manualBlackOpening) {
                showManualBlackOpening()
                publish()
            } else if (myColor == 0 || state.history.isEmpty()) {
                sidePromptPending = true
                resultText = "开局前先选择 AI 执棋方：AI 执黑可自动开局，也可由你指定黑棋首手；AI 执白则等待你录入对手黑棋。"
                tone = MessageTone.NEUTRAL
                publish()
            } else {
                resumeSavedGame()
            }
        }
    }

    fun dispose() {
        destroyed = true
        autoRequestId++
        proRequestId++
        downloadToken++
        autoJob?.cancel()
        proJob?.cancel()
        liveReviewJob?.cancel()
        downloadJob?.cancel()
        autoJob = null
        proJob = null
        liveReviewJob = null
        downloadJob = null
    }

    fun syncStoreForPage() {
        val copy = state.copyState()
        copy.toMove = if (proMode) analyzeColor else if (myColor != 0) currentTurn() else copy.toMove
        ProStore.updateBoard(copy)
    }

    fun consumePendingFocus() {
        val focus = ProStore.pendingFocus ?: return
        ProStore.pendingFocus = null
        if (!state.inBoard(focus.first, focus.second)) return
        focusTarget = focus
        focusSeq++
        notice("已定位到 ${Coord.name(focus.first, focus.second)}")
    }

    fun onViewportChanged(viewport: BoardViewport) {
        savedViewport = viewport
    }

    fun clearNotice(seq: Int) {
        if (seq == noticeSeq && noticeText != null) {
            noticeText = null
            publish()
        }
    }

    // ------------------------------------------------------------ 开局 / 模式 / 设置

    fun selectSide(color: Int, manualOpening: Boolean = false) {
        if (color != GameState.BLACK && color != GameState.WHITE) return
        cancelAutoAnalysis()
        cancelProJobs()
        if (proMode) {
            proMode = false
            proSettings.proMode = false
        }
        pendingAutoAfterInstall = false
        sidePromptPending = false
        myColor = color
        manualBlackOpening = color == GameState.BLACK && manualOpening
        recommendation = null
        clearProOverlayFields()
        liveReviewText = ""
        focusTarget = null
        state.clear()
        state.toMove = color
        ProStore.clearAnalysisForBoardChange()
        savedViewport = null
        viewportResetSeq++
        prefs.edit()
            .putInt(KEY_MY_COLOR, color)
            .putString(KEY_STATE, state.serialize())
            .putBoolean(KEY_MANUAL_BLACK_OPENING, manualBlackOpening)
            .commit()
        refreshBoardInternal()
        if (manualBlackOpening) {
            showManualBlackOpening()
            publish()
        } else if (color == GameState.BLACK) {
            startAiMove()
        } else {
            showWaitingForOpponent(initial = true)
            if (!EngineAssets.hasValidAssets(appContext)) {
                pendingAutoAfterInstall = false
            }
            publish()
        }
    }

    /** 从弹层切到专业分析：保留当前棋子，按 V2 规则决定分析方与录入颜色。 */
    fun switchToProMode() {
        if (proMode) return
        cancelAutoAnalysis()
        manualBlackOpening = false
        prefs.edit().remove(KEY_MANUAL_BLACK_OPENING).apply()
        proMode = true
        proSettings.proMode = true
        if (myColor != 0) {
            analyzeColor = if (state.history.isEmpty()) myColor else currentTurn()
        } else {
            analyzeColor = proSettings.analyzeColor
        }
        proSettings.analyzeColor = analyzeColor
        entryColor = state.history.lastOrNull()?.let { GameState.opponent(it.color) } ?: proSettings.entryColor
        proSettings.entryColor = entryColor
        state.toMove = analyzeColor
        recommendation = null
        clearProOverlayFields()
        liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
        refreshBoardInternal()
        saveState()
        resultText = if (state.history.isEmpty()) {
            "已切换到专业分析模式：自由录入黑白后点「开始分析」。"
        } else {
            "已保留当前 ${state.history.size} 手，可将分析方切为${GameState.colorName(analyzeColor)}后开始分析。"
        }
        tone = MessageTone.NEUTRAL
        publish()
    }

    /** 切回全自动代脑；由调用方先确认，[clearExisting] 为 true 时清空历史。 */
    fun enterAutoMode(clearExisting: Boolean) {
        cancelAutoAnalysis()
        cancelProJobs()
        if (clearExisting) {
            state.clear()
            ProStore.clearAnalysisForBoardChange()
            clearProOverlayFields()
        }
        proMode = false
        proSettings.proMode = false
        myColor = 0
        manualBlackOpening = false
        recommendation = null
        state.toMove = GameState.BLACK
        savedViewport = null
        viewportResetSeq++
        prefs.edit().remove(KEY_MY_COLOR).remove(KEY_MANUAL_BLACK_OPENING).putString(KEY_STATE, state.serialize()).apply()
        refreshBoardInternal()
        saveState()
        resultText = "已切回全自动代脑。请选择 AI 执黑或执白后开始新对局。"
        tone = MessageTone.NEUTRAL
        sidePromptPending = true
        publish()
    }

    fun confirmClearProBoard() {
        if (state.history.isEmpty() && !proBusy) {
            notice("棋盘已经是空的")
            return
        }
        cancelProJobs()
        state.clear()
        state.toMove = analyzeColor
        clearProOverlayFields()
        liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
        ProStore.clearAnalysisForBoardChange()
        refreshBoardInternal()
        saveState()
        resultText = "棋盘已清空。自由录入黑白后点「开始分析」。"
        tone = MessageTone.NEUTRAL
        publish()
    }

    fun applyBoardSize(newCols: Int, newRows: Int): Boolean {
        if (!GameState.validSize(newCols) || !GameState.validSize(newRows)) {
            notice("棋盘行列必须在 ${GameState.MIN_SIZE}–${GameState.MAX_SIZE} 之间")
            return false
        }
        if (newCols == state.cols && newRows == state.rows) {
            notice("棋盘尺寸没有变化")
            return false
        }
        cancelAutoAnalysis()
        cancelProJobs()
        recommendation = null
        pendingAutoAfterInstall = false
        clearProOverlayFields()
        state.changeSize(newCols, newRows)
        if (proMode) state.toMove = analyzeColor
        ProStore.clearAnalysisForBoardChange()
        savedViewport = null
        viewportResetSeq++
        refreshBoardInternal()
        saveState()
        notice("棋盘已切换为 $newCols 列 × $newRows 行")
        if (proMode) {
            resultText = "棋盘已切换为 $newCols 列 × $newRows 行，已清空棋局。请录入棋子后重新分析。"
            tone = MessageTone.NEUTRAL
            liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
            publish()
            return true
        }
        if (myColor == 0) {
            sidePromptPending = true
            resultText = "棋盘已切换为 $newCols 列 × $newRows 行，请选择 AI 执棋方。"
            tone = MessageTone.NEUTRAL
            publish()
            return true
        }
        if (currentTurn() == myColor) {
            startAiMove()
        } else {
            showWaitingForOpponent(initial = true)
            publish()
        }
        return true
    }

    fun setStrength(strength: Strength) {
        if (proMode) return
        if (state.strength == strength) return
        val wasAiTurn = myColor != 0 && state.findWinLine() == null && !state.isFull() && currentTurn() == myColor
        if (wasAiTurn) cancelAutoAnalysis()
        state.strength = strength
        // 保留旧 API 时也只写统一档位这一处来源；首页不再暴露独立的四档强度入口。
        proSettings.tier = strength.toAnalysisTier()
        saveState()
        if (wasAiTurn) {
            notice("思考档位已调整为「${proSettings.tier.label}」，AI 正在重新计算…")
            startAiMove()
        } else {
            notice("思考档位已调整为「${proSettings.tier.label}」")
            refreshBoardInternal()
            publish()
        }
    }

    fun setAnalyzeColor(color: Int) {
        if (!proMode) return
        if (color != GameState.BLACK && color != GameState.WHITE) return
        if (analyzeColor == color) return
        cancelProJobs()
        analyzeColor = color
        proSettings.analyzeColor = color
        entryColor = GameState.opponent(color)
        proSettings.entryColor = entryColor
        state.toMove = color
        clearProAnalysisForBoardChange(keepInstruction = false)
        refreshBoardInternal()
        saveState()
        resultText = "分析方已切换为${GameState.colorName(color)}；点击「开始分析」按新视角计算。"
        tone = MessageTone.NEUTRAL
        publish()
    }

    fun setEntryColor(color: Int) {
        if (!proMode) return
        if (color != GameState.BLACK && color != GameState.WHITE) return
        entryColor = color
        proSettings.entryColor = color
        notice("之后点击交叉点将录入${GameState.colorName(color)}")
    }

    fun setTier(tier: AnalysisTier) {
        if (proMode) {
            if (proSettings.tier == tier) return
            cancelProJobs()
            proSettings.tier = tier
            refreshBoardInternal()
            resultText = "分析档位：${tier.label} — ${tier.targetHint}；${if (tier.needsLlm) "包含本地语言模型分析" else "不使用语言模型"}"
            tone = MessageTone.NEUTRAL
            publish()
            return
        }
        if (proSettings.tier == tier) return
        val wasAiTurn = myColor != 0 && state.findWinLine() == null && !state.isFull() && currentTurn() == myColor
        if (wasAiTurn) cancelAutoAnalysis()
        proSettings.tier = tier
        state.strength = tier.toLegacyStrength()
        saveState()
        if (wasAiTurn) {
            notice("思考档位已调整为「${tier.label}」，AI 正在重新计算…")
            startAiMove()
        } else {
            notice("思考档位已调整为「${tier.label}」")
            refreshBoardInternal()
            publish()
        }
    }

    // ------------------------------------------------------------ 棋盘输入

    fun onBoardTapped(x: Int, y: Int) {
        if (proMode) {
            onProBoardTapped(x, y)
            return
        }
        if (myColor == 0) {
            sidePromptPending = true
            notice("请先选择 AI 执棋方")
            return
        }
        if (manualBlackOpening && state.history.isEmpty()) {
            val existing = state.stoneAt(x, y)
            if (existing != GameState.EMPTY) {
                notice("${Coord.name(x, y)} 已有${GameState.colorName(existing)}，请点空交叉点")
                return
            }
            if (!state.place(x, y, GameState.BLACK)) return
            manualBlackOpening = false
            recommendation = null
            ProStore.clearAnalysisForBoardChange()
            refreshBoardInternal()
            prefs.edit()
                .putBoolean(KEY_MANUAL_BLACK_OPENING, false)
                .putString(KEY_STATE, state.serialize())
                .commit()
            resultText = "已按你的选择落下黑棋首手 ${Coord.name(x, y)}。现在请录入对方白棋；之后 AI 会自动下黑棋。"
            tone = MessageTone.NEUTRAL
            publish()
            return
        }
        if (autoBusy && currentTurn() == myColor) {
            notice("AI 正在计算${GameState.colorName(myColor)}，请稍候")
            return
        }
        val win = state.findWinLine()
        if (win != null) {
            notice("本局已结束，请点「新开一局」")
            return
        }
        if (state.isFull()) {
            notice("棋盘已满，请点「新开一局」")
            return
        }
        if (currentTurn() == myColor) {
            // 轮到 AI（引擎资源未就绪或上次失败）：点棋盘重试，而不是错误录入对方棋子。
            startAiMove()
            return
        }
        val existing = state.stoneAt(x, y)
        if (existing != GameState.EMPTY) {
            notice("${Coord.name(x, y)} 已有${GameState.colorName(existing)}，请点空交叉点")
            return
        }
        val color = opponentColor()
        if (!state.place(x, y, color)) return
        recommendation = null
        refreshBoardInternal()
        saveState()
        val winNow = state.findWinLine()
        if (winNow != null) {
            showGameOver(winNow)
            return
        }
        if (state.isFull()) {
            showDraw()
            return
        }
        val idx = state.history.size
        val lastCoord = Coord.name(x, y) + "（第 ${x + 1} 列，第 ${y + 1} 行）"
        notice("已录入对方 ${GameState.colorName(color)} $lastCoord，作为第 $idx 手")
        startAiMove()
    }

    fun onStoneLongPress(x: Int, y: Int) {
        if (!proMode) {
            notice("自动对弈请用「悔棋」撤回上一轮落子")
            return
        }
        if (proBusy) {
            notice("正在分析：请先点「停止」再移除棋子")
            return
        }
        val color = state.stoneAt(x, y)
        if (color == GameState.EMPTY) return
        if (state.removeAt(x, y)) {
            state.toMove = analyzeColor
            entryColor = color
            proSettings.entryColor = color
            clearProAnalysisForBoardChange()
            refreshBoardInternal()
            saveState()
            notice("已移除 ${Coord.name(x, y)} 的${GameState.colorName(color)}")
            publish()
            if (state.history.isNotEmpty() && state.history.last().color != analyzeColor) scheduleLiveReview()
        }
    }

    fun undoLastRound() {
        if (proMode) {
            undoProMove()
            return
        }
        if (myColor == 0) return
        cancelAutoAnalysis()
        pendingAutoAfterInstall = false
        val removed = ArrayList<Move>()
        if (state.history.lastOrNull()?.color == myColor) {
            state.undo()?.let { removed.add(it) }
        }
        if (state.history.lastOrNull()?.color == opponentColor()) {
            state.undo()?.let { removed.add(it) }
        }
        recommendation = null
        if (removed.isEmpty()) {
            notice("还没有可悔棋的落子")
            refreshBoardInternal()
            publish()
            return
        }
        refreshBoardInternal()
        saveState()
        val desc = removed.joinToString("、") { "${GameState.colorName(it.color)} ${Coord.name(it.x, it.y)}" }
        if (currentTurn() == myColor) {
            notice("已悔棋：撤回 $desc，AI 重新计算…")
            startAiMove()
        } else {
            resultText = "已悔棋：撤回 $desc"
            tone = MessageTone.NEUTRAL
            showWaitingForOpponent(initial = state.history.isEmpty())
            publish()
            notice("已悔棋：撤回 $desc")
        }
    }

    private fun undoProMove() {
        if (proBusy) {
            notice("正在分析：请先点「停止」再悔棋")
            return
        }
        val removed = state.undo()
        if (removed == null) {
            notice("还没有可悔棋的棋子")
            return
        }
        state.toMove = analyzeColor
        entryColor = removed.color
        proSettings.entryColor = entryColor
        clearProAnalysisForBoardChange()
        refreshBoardInternal()
        saveState()
        notice("已悔棋：移除 ${GameState.colorName(removed.color)} ${Coord.name(removed.x, removed.y)}")
        publish()
        if (state.history.isNotEmpty() && state.history.last().color != analyzeColor) scheduleLiveReview()
    }

    private fun onProBoardTapped(x: Int, y: Int) {
        if (proBusy) {
            notice("正在分析：请先点「停止」再录入棋子")
            return
        }
        val existing = state.stoneAt(x, y)
        if (existing != GameState.EMPTY) {
            notice("${Coord.name(x, y)} 已有${GameState.colorName(existing)}；长按棋子可移除")
            return
        }
        if (state.findWinLine() != null) {
            notice("棋盘已出现五连；可悔棋、清空或新开一局")
            return
        }
        if (state.isFull()) {
            notice("棋盘已满")
            return
        }
        val placedColor = entryColor
        if (!state.place(x, y, placedColor)) return
        state.toMove = analyzeColor
        entryColor = GameState.opponent(placedColor)
        proSettings.entryColor = entryColor
        clearProAnalysisForBoardChange()
        refreshBoardInternal()
        saveState()
        notice("已录入${GameState.colorName(placedColor)} ${Coord.name(x, y)}（第 ${x + 1} 列，第 ${y + 1} 行）")
        val win = state.findWinLine()
        if (win != null) {
            resultText = "${GameState.colorName(win.first().color)}已五连。可点「悔棋一手」或「清空棋盘」。"
            tone = MessageTone.ACCENT
            publish()
            return
        }
        publish()
        if (placedColor != analyzeColor) scheduleLiveReview()
    }

    // ------------------------------------------------------------ 全自动代脑

    private fun startAiMove() {
        if (myColor == 0) return
        if (manualBlackOpening && state.history.isEmpty()) {
            showManualBlackOpening()
            publish()
            return
        }
        if (autoJob?.isActive == true) return
        val win = state.findWinLine()
        if (win != null) {
            showGameOver(win)
            return
        }
        if (state.isFull()) {
            showDraw()
            return
        }
        if (currentTurn() != myColor) {
            showWaitingForOpponent()
            publish()
            return
        }
        if (!EngineAssets.hasValidAssets(appContext)) {
            pendingAutoAfterInstall = true
            resultText = "需要先准备 Rapfi 离线引擎资源；下载完成后会自动计算${GameState.colorName(myColor)}的落手。\n点击右上角引擎状态打开「准备离线引擎」。"
            tone = MessageTone.WARNING
            refreshBoardInternal()
            publish()
            return
        }
        cancelAutoAnalysis()
        val tier = proSettings.tier
        val request = AnalysisRequest(
            cols = state.cols,
            rows = state.rows,
            stones = state.stones(),
            analyzingColor = myColor,
            strength = tier.toLegacyStrength(),
            timeBudgetMs = tier.rapfiPrimaryMs,
            maxDepthOverride = tier.maxDepth,
        )
        val requestVersion = state.version
        val requestId = ++autoRequestId
        recommendation = null
        autoBusy = true
        autoProgressText = null
        autoStartedAtMs = SystemClock.elapsedRealtime()
        resultText = "AI 正在按「${tier.label}」档计算${GameState.colorName(myColor)}的最佳落手…"
        tone = MessageTone.NEUTRAL
        publish()

        val job = scope.launch {
            try {
                val rec = withContext(Dispatchers.IO) {
                    engine.analyze(request) { completed, total ->
                        mainHandler.post {
                            if (destroyed) return@post
                            if (requestId != autoRequestId || !autoBusy) return@post
                            val text = if (total > 1) {
                                autoProgressText = "Rapfi 分段分析中：$completed / $total 个局部棋盘…"
                                "AI 正在计算${GameState.colorName(myColor)}：$completed / $total 个局部棋盘…"
                            } else {
                                autoProgressText = null
                                "AI 正在按「${tier.label}」档计算${GameState.colorName(myColor)}的最佳落手…"
                            }
                            resultText = text
                            publish()
                        }
                    }
                }
                if (destroyed || requestId != autoRequestId || state.version != requestVersion) return@launch
                if (rec.color != myColor || !state.inBoard(rec.x, rec.y) || state.stoneAt(rec.x, rec.y) != GameState.EMPTY) {
                    throw IllegalStateException("引擎返回了无效落点 ${rec.coord}")
                }
                if (!state.place(rec.x, rec.y, rec.color)) {
                    throw IllegalStateException("无法在 ${rec.coord} 落子")
                }
                recommendation = rec
                autoJob = null
                autoBusy = false
                autoStartedAtMs = null
                autoProgressText = null
                refreshBoardInternal()
                saveState()

                val opening = state.history.size == 1
                val winAfter = state.findWinLine()
                val seconds = String.format(Locale.US, "%.1f", rec.elapsedMs / 1000.0)
                val base = "推荐：${GameState.colorName(rec.color)} ${rec.coord}（第 ${rec.x + 1} 列，第 ${rec.y + 1} 行）\n" +
                    "档位 ${tier.label} · $seconds 秒 · ${rec.modeDescription()}"
                val next = when {
                    winAfter != null -> "${GameState.colorName(rec.color)}已五连，AI 获胜！点击「新开一局」再来。"
                    state.isFull() -> "棋盘已满，平局。点击「新开一局」再来。"
                    opening -> "已自动落下第一手；请在棋盘上录入对方${GameState.colorName(opponentColor())}的落子。"
                    else -> "已自动落子；请录入对方（${GameState.colorName(opponentColor())}）在纸上的下一手。"
                }
                resultText = "$base\n$next"
                tone = if (winAfter != null) MessageTone.ACCENT else MessageTone.NEUTRAL
                publish()
            } catch (e: CancellationException) {
                // 新落子/悔棋/切模式会取消旧任务
            } catch (e: Exception) {
                if (!destroyed && requestId == autoRequestId) {
                    autoJob = null
                    autoBusy = false
                    autoStartedAtMs = null
                    autoProgressText = null
                    recommendation = null
                    refreshBoardInternal()
                    resultText = "分析失败：${e.message ?: "未知错误"}\n点击棋盘可重试，或点「悔棋」撤回上一手。"
                    tone = MessageTone.DANGER
                    publish()
                }
            } finally {
                if (requestId == autoRequestId) {
                    autoJob = null
                    autoBusy = false
                    autoStartedAtMs = null
                    autoProgressText = null
                    publish()
                }
            }
        }
        if (job.isActive) autoJob = job else if (autoJob === job) autoJob = null
    }

    private fun resumeSavedGame() {
        val win = state.findWinLine()
        if (win != null) {
            showGameOver(win)
        } else if (state.isFull()) {
            showDraw()
        } else if (currentTurn() == myColor) {
            mainHandler.post { if (!destroyed) startAiMove() }
        } else {
            showWaitingForOpponent(initial = state.history.isEmpty())
            publish()
        }
    }

    private fun showManualBlackOpening() {
        sidePromptPending = false
        pendingAutoAfterInstall = false
        resultText = "AI 执黑 · 我选首手：点击棋盘任意空点落下黑棋首手；随后录入对方白棋，AI 会自动下黑棋。想直接自动开局，可重新打开执棋方并选择「AI 执黑 · 自动开局」。"
        tone = MessageTone.NEUTRAL
    }

    private fun showWaitingForOpponent(initial: Boolean = false) {
        if (myColor == 0) return
        val op = opponentColor()
        val line = if (initial || state.history.isEmpty()) {
            "请录入对方（${GameState.colorName(op)}）的第一手落子"
        } else {
            "请录入对方（${GameState.colorName(op)}）在纸上的落子位置"
        }
        resultText = "$line\n点棋盘交叉点即可录入；AI 随后自动计算并落下${GameState.colorName(myColor)}。"
        tone = MessageTone.NEUTRAL
        refreshBoardInternal()
    }

    private fun showGameOver(win: List<Move>) {
        refreshBoardInternal()
        val winner = win.firstOrNull()?.color ?: return
        resultText = if (winner == myColor) {
            "${GameState.colorName(winner)}已五连，AI 获胜！\n点击「新开一局」再来。"
        } else {
            "对方（${GameState.colorName(winner)}）已五连，本局结束。\n点击「新开一局」再来。"
        }
        tone = if (winner == myColor) MessageTone.ACCENT else MessageTone.DANGER
        publish()
    }

    private fun showDraw() {
        refreshBoardInternal()
        resultText = "棋盘已满，平局。\n点击「新开一局」再来。"
        tone = MessageTone.ACCENT
        publish()
    }

    private fun cancelAutoAnalysis() {
        autoRequestId++
        autoJob?.cancel()
        autoJob = null
        autoBusy = false
        autoProgressText = null
        autoStartedAtMs = null
    }

    // ------------------------------------------------------------ 专业分析

    fun startProAnalysis() {
        if (!proMode) return
        if (proBusy) {
            notice("AI 正在分析，请稍候或点「停止」")
            return
        }
        if (state.findWinLine() != null) {
            notice("棋局已经出现五连，已结束的局面不再推荐落点")
            return
        }
        if (state.isFull()) {
            notice("棋盘已满")
            return
        }
        if (!EngineAssets.hasValidAssets(appContext)) {
            resultText = "需要先准备 Rapfi 离线引擎资源（主力引擎）。点击右上角引擎状态打开「准备离线引擎」下载后再分析。"
            tone = MessageTone.WARNING
            publish()
            return
        }
        liveReviewJob?.cancel()
        liveReviewJob = null
        proJob?.cancel()
        val requestVersion = state.version
        val requestColor = analyzeColor
        state.toMove = requestColor
        val stateCopy = state.copyState()
        val tier = proSettings.tier
        ProStore.clearAnalysisForBoardChange()
        recommendation = null
        proCandidates = emptyList()
        proMustBlock = emptyList()
        proDangerPoints = emptyList()
        liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
        val requestId = ++proRequestId
        proBusy = true
        proProgressStage = "准备"
        proProgressDetail = ""
        proStep = 0
        proTotalSteps = 0
        resultText = "[准备] ${tier.label}：${tier.targetHint}，Rapfi 主力 ${tier.rapfiPrimaryMs}ms / 最多 ${tier.maxDepth} 层"
        tone = MessageTone.NEUTRAL
        refreshBoardInternal()
        publish()

        val job = scope.launch {
            var latestPartial: ProAnalysisResult? = null
            try {
                val runner = proRunnerFactory(appContext)
                val result = runner.analyze(
                    state = stateCopy,
                    tier = tier,
                    onProgress = { p ->
                        mainHandler.post {
                            if (destroyed) return@post
                            if (requestId != proRequestId || !proMode) return@post
                            proProgressStage = p.stage
                            proProgressDetail = p.detail
                            proStep = p.step
                            proTotalSteps = p.totalSteps
                            resultText = "[${p.stage}] ${p.detail}"
                            tone = MessageTone.NEUTRAL
                            publish()
                        }
                    },
                    onPartial = { partial ->
                        mainHandler.post {
                            if (destroyed) return@post
                            if (requestId != proRequestId || !proMode) return@post
                            latestPartial = partial
                            applyProResult(partial, final = false)
                        }
                    },
                )
                if (destroyed || requestId != proRequestId || state.version != requestVersion || !proMode || analyzeColor != requestColor) {
                    return@launch
                }
                applyProResult(result, final = true)
                saveState()
            } catch (e: CancellationException) {
                if (!destroyed && requestId == proRequestId && proMode) {
                    val partial = latestPartial
                    if (partial != null) {
                        val stopped = partial.copy(partial = true, cancelled = true)
                        ProStore.result = stopped
                        applyProResult(stopped, final = false)
                        resultText = "已停止分析，保留已完成的部分结果：\n" + proSummaryLine(stopped)
                        tone = MessageTone.WARNING
                        publish()
                    } else {
                        resultText = "已停止分析，尚未得到可用结果。"
                        tone = MessageTone.NEUTRAL
                        publish()
                    }
                }
            } catch (e: Exception) {
                if (!destroyed && requestId == proRequestId) {
                    resultText = "分析失败：${e.message ?: "未知错误"}\n可检查 Rapfi 离线资源、降低档位或清空非法局面后重试。"
                    tone = MessageTone.DANGER
                    publish()
                }
            } finally {
                if (requestId == proRequestId) {
                    proJob = null
                    proBusy = false
                    proStep = 0
                    proTotalSteps = 0
                    publish()
                }
            }
        }
        if (job.isActive) proJob = job else if (proJob === job) proJob = null
    }

    fun stopProAnalysis() {
        if (!proBusy) return
        resultText = "正在停止分析…"
        tone = MessageTone.WARNING
        publish()
        proJob?.cancel()
    }

    private fun applyProResult(result: ProAnalysisResult, final: Boolean) {
        ProStore.result = result
        proCandidates = result.candidates
        proMustBlock = result.threats.mustBlock
        proDangerPoints = result.threats.opponentOpenFourDanger
        val best = result.best
        if (best != null && state.inBoard(best.x, best.y) && state.stoneAt(best.x, best.y) == GameState.EMPTY) {
            recommendation = Recommendation(
                x = best.x,
                y = best.y,
                color = result.analyzingColor,
                strength = proSettings.tier.toLegacyStrength(),
                elapsedMs = result.elapsedMsTotal,
                evalText = best.evalText,
                windowCount = 1,
                tiled = false,
                evalScore = best.score,
                depth = best.depth,
                nodes = best.nodes,
            )
        } else {
            recommendation = null
        }
        val head = when {
            result.cancelled -> "已停止（保留部分结果）"
            !final || result.partial -> "分析中（部分结果已更新）"
            else -> "分析完成"
        }
        resultText = "$head\n${proSummaryLine(result)}\n点「分析详情」查看引擎/语言模型意见、威胁与胜率估算。"
        tone = if (final && !result.partial && !result.cancelled) MessageTone.ACCENT else MessageTone.NEUTRAL
        refreshBoardInternal()
        publish()
    }

    private fun proSummaryLine(result: ProAnalysisResult): String {
        val sb = StringBuilder()
        val best = result.best
        if (best != null) {
            sb.append("首选 ${best.coord}（${best.sources.joinToString("、")}）")
            best.evalText?.let { sb.append(" 评分 $it") }
        } else {
            sb.append("未得到有效候选")
        }
        val others = result.candidates.filter { it.rank != 1 }.sortedBy { it.rank }.take(2)
        if (others.isNotEmpty()) {
            sb.append("；备选 ").append(others.joinToString("、") { "${it.rank}.${it.coord}" })
        }
        sb.append("\n${result.tier.label} · ${result.elapsedMsTotal}ms · ${result.advantageText}")
        return sb.toString()
    }

    private fun scheduleLiveReview() {
        liveReviewJob?.cancel()
        liveReviewJob = null
        val history = state.stones()
        val index = history.lastIndex
        if (index < 0) return
        val move = history[index]
        if (move.color == analyzeColor) {
            liveReviewText = "对手实时评价：最近一手为分析方（${GameState.colorName(move.color)}），仅在录入对方棋步后评价。"
            publish()
            return
        }
        val requestVersion = state.version
        val cols = state.cols
        val rows = state.rows
        val label = "第 ${index + 1} 手 ${GameState.colorName(move.color)} ${Coord.name(move.x, move.y)}"
        liveReviewText = "对手实时评价：正在重建 $label 落子前的局面并短搜索…"
        publish()
        liveReviewJob = scope.launch {
            try {
                val ready = EngineAssets.hasValidAssets(appContext)
                val review = MoveEvaluator(engine, ready).evaluate(
                    cols = cols,
                    rows = rows,
                    history = history,
                    index = index,
                    budgetMs = 280L,
                    allowEngine = ready && !proBusy,
                )
                if (destroyed || requestVersion != state.version || !proMode) return@launch
                ProStore.liveReview = review
                ProStore.liveReviewLabel = label
                val basis = if (review.engineBestCoord != null) "引擎首选 ${review.engineBestCoord}" else "引擎未参与，仅棋型初筛"
                liveReviewText = "对手实时评价 · $label：${review.grade} — ${review.summary}（$basis）"
                publish()
            } catch (e: CancellationException) {
                // 新落子或离开页面时取消
            } catch (e: Exception) {
                if (!destroyed && requestVersion == state.version && proMode) {
                    liveReviewText = "对手实时评价失败：${e.message ?: "未知错误"}"
                    publish()
                }
            }
        }
    }

    private fun clearProAnalysisForBoardChange(keepInstruction: Boolean = false) {
        recommendation = null
        clearProOverlayFields()
        ProStore.clearAnalysisForBoardChange()
        liveReviewText = "对手实时评价：录入对方棋子后自动评价最近一手"
        if (!keepInstruction) {
            resultText = "棋盘已变化，请重新点「开始分析」。"
            tone = MessageTone.NEUTRAL
        }
    }

    private fun clearProOverlayFields() {
        proCandidates = emptyList()
        proMustBlock = emptyList()
        proDangerPoints = emptyList()
    }

    private fun cancelProJobs() {
        proRequestId++
        proJob?.cancel()
        proJob = null
        liveReviewJob?.cancel()
        liveReviewJob = null
        proBusy = false
        proProgressStage = ""
        proProgressDetail = ""
        proStep = 0
        proTotalSteps = 0
    }

    // ------------------------------------------------------------ 引擎资源准备

    fun startEngineDownload() {
        if (downloadJob?.isActive == true) return
        val token = ++downloadToken
        downloadJob?.cancel()
        engineDownloading = true
        engineDownloadPercent = 0
        engineDownloadMessage = "正在连接服务器…"
        engineDownloadError = null
        publish()
        downloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    EngineAssets.downloadAndInstall(
                        appContext,
                        onProgress = { downloaded, total ->
                            mainHandler.post {
                                if (destroyed || token != downloadToken) return@post
                                val safeTotal = if (total > 0) total else EngineAssets.ASSET_SIZE
                                engineDownloadPercent = ((downloaded * 100L) / safeTotal).coerceIn(0L, 100L).toInt()
                                engineDownloadMessage = "正在下载并校验引擎资源… ${formatMb(downloaded)} / ${formatMb(safeTotal)}"
                                publish()
                            }
                        },
                        isCancelled = { token != downloadToken },
                    )
                }
                if (destroyed || token != downloadToken) return@launch
                engineDownloading = false
                engineDownloadPercent = 100
                engineDownloadMessage = "引擎资源已校验并安装"
                engineDownloadError = null
                publish()
                notice("离线引擎已就绪，后续断网也能自动算棋")
                if (pendingAutoAfterInstall) {
                    pendingAutoAfterInstall = false
                    startAiMove()
                }
            } catch (e: CancellationException) {
                if (!destroyed && token == downloadToken) {
                    engineDownloading = false
                    engineDownloadMessage = "已取消下载"
                    publish()
                }
            } catch (e: Exception) {
                if (!destroyed && token == downloadToken) {
                    engineDownloading = false
                    engineDownloadError = e.message ?: "网络连接失败"
                    engineDownloadMessage = "下载失败"
                    publish()
                }
            }
        }
    }

    fun cancelEngineDownload() {
        downloadToken++
        downloadJob?.cancel()
        downloadJob = null
        engineDownloading = false
        engineDownloadMessage = "已取消下载"
        publish()
    }

    fun installBundledFallback() {
        if (engineDownloading) return
        val token = ++downloadToken
        engineDownloading = true
        engineDownloadPercent = 0
        engineDownloadError = null
        engineDownloadMessage = "正在启用内置备用引擎资源…"
        publish()
        downloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { EngineAssets.installBundledFallback(appContext) }
                if (destroyed || token != downloadToken) return@launch
                engineDownloading = false
                engineDownloadPercent = 100
                engineDownloadMessage = "已启用内置备用引擎资源，可离线使用"
                engineDownloadError = null
                publish()
                notice("已启用内置备用引擎资源，可离线使用")
                if (pendingAutoAfterInstall) {
                    pendingAutoAfterInstall = false
                    startAiMove()
                }
            } catch (e: CancellationException) {
                if (!destroyed && token == downloadToken) {
                    engineDownloading = false
                    engineDownloadMessage = "已取消"
                    publish()
                }
            } catch (e: Exception) {
                if (!destroyed && token == downloadToken) {
                    engineDownloading = false
                    engineDownloadError = "内置资源安装失败：${e.message ?: "未知错误"}"
                    engineDownloadMessage = "内置资源安装失败"
                    publish()
                }
            }
        }
    }

    private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.2f MB", bytes / 1024.0 / 1024.0)

    // ------------------------------------------------------------ 状态合成

    private fun opponentColor(): Int = GameState.opponent(myColor)

    /** 与 V2 MainActivity 一致：自动对弈的轮次由最后一手颜色推导，不依赖额外的手动换边。 */
    private fun currentTurn(): Int {
        val last = state.history.lastOrNull()
        return if (last == null) GameState.BLACK else GameState.opponent(last.color)
    }

    private fun refreshBoardInternal() {
        if (proMode) state.toMove = analyzeColor
        runCatching { ProStore.updateBoard(state.copyState()) }
    }

    private fun notice(text: String) {
        noticeText = text
        noticeSeq++
        publish()
    }

    private fun saveState() {
        prefs.edit().putString(KEY_STATE, state.serialize()).apply()
    }

    private fun publish() {
        if (destroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { if (!destroyed) publish() }
            return
        }
        val st = state
        val win = st.findWinLine()
        val cols = st.cols
        val rows = st.rows
        val recTitle: String
        val recMeta: String?
        if (proMode) {
            val rec = recommendation
            if (rec != null) {
                recTitle = "推荐 ${rec.coord} · ${GameState.colorName(rec.color)}"
                val result = ProStore.result
                recMeta = if (result != null) "${result.tier.label} · ${result.elapsedMsTotal}ms" else proSettings.tier.label
            } else if (proBusy) {
                recTitle = "正在分析 · ${proSettings.tier.label}"
                recMeta = if (proTotalSteps > 0) "$proStep / $proTotalSteps" else proProgressStage.ifBlank { null }
            } else {
                recTitle = "等待分析"
                recMeta = "分析${GameState.colorName(analyzeColor)} · ${proSettings.tier.label}"
            }
        } else {
            val rec = recommendation
            when {
                myColor == 0 -> {
                    recTitle = "尚未选择执棋方"
                    recMeta = null
                }
                win != null -> {
                    recTitle = "五连达成 · ${GameState.colorName(win.first().color)}胜"
                    recMeta = "${st.history.size} 手"
                }
                st.isFull() -> {
                    recTitle = "棋盘已满 · 平局"
                    recMeta = "${st.history.size} 手"
                }
                manualBlackOpening && st.history.isEmpty() -> {
                    recTitle = "请选择黑棋首手"
                    recMeta = "你选位 · AI 执黑"
                }
                autoBusy -> {
                    recTitle = "AI 正在计算${GameState.colorName(myColor)}"
                    recMeta = proSettings.tier.label
                }
                rec != null -> {
                    recTitle = "AI 推荐 ${rec.coord} · ${GameState.colorName(rec.color)}"
                    recMeta = "${proSettings.tier.label} · ${String.format(Locale.US, "%.1f", rec.elapsedMs / 1000.0)} 秒 · ${rec.modeDescription()}"
                }
                else -> {
                    val mine = if (myColor == GameState.BLACK) "黑" else "白"
                    if (currentTurn() == myColor) {
                        recTitle = "等待 AI 落子"
                        recMeta = "AI 执$mine"
                    } else {
                        recTitle = "等待对手落子"
                        recMeta = "AI 执$mine · 录入${GameState.colorName(currentTurn())}"
                    }
                }
            }
        }
        ui = MatchUiState(
            rev = ui.rev + 1,
            cols = cols,
            rows = rows,
            stoneCount = st.history.size,
            proMode = proMode,
            myColor = myColor,
            manualBlackOpening = manualBlackOpening,
            strength = if (proMode) st.strength else proSettings.tier.toLegacyStrength(),
            engineReady = EngineAssets.hasValidAssets(appContext),
            recommendation = recommendation,
            winLine = win,
            autoBusy = autoBusy,
            autoProgressText = autoProgressText,
            autoStartedAtMs = autoStartedAtMs,
            summaryLine = summaryLine(st, win),
            recommendationTitle = recTitle,
            recommendationMeta = recMeta,
            resultText = resultText,
            tone = tone,
            proAnalyzeColor = analyzeColor,
            proEntryColor = entryColor,
            proTier = proSettings.tier,
            proBusy = proBusy,
            proProgressStage = proProgressStage,
            proProgressDetail = proProgressDetail,
            proStep = proStep,
            proTotalSteps = proTotalSteps,
            proResult = ProStore.result,
            candidates = proCandidates,
            mustBlock = proMustBlock,
            dangerPoints = proDangerPoints,
            liveReviewText = liveReviewText,
            noticeText = noticeText,
            noticeSeq = noticeSeq,
            viewportResetSeq = viewportResetSeq,
            focusSeq = focusSeq,
            focusTarget = focusTarget,
            engineDownloading = engineDownloading,
            engineDownloadPercent = engineDownloadPercent,
            engineDownloadMessage = engineDownloadMessage,
            engineDownloadError = engineDownloadError,
        )
    }

    private fun summaryLine(st: GameState, win: List<Move>?): String {
        if (proMode) {
            val extra = when {
                win != null -> " · ${GameState.colorName(win.first().color)}五连"
                st.isFull() -> " · 棋盘已满"
                else -> ""
            }
            return "专业模式 · 第 ${st.history.size} 手 · 分析${GameState.colorName(analyzeColor)}$extra"
        }
        if (myColor == 0) return "尚未选择执棋方"
        val mine = if (myColor == GameState.BLACK) "黑" else "白"
        val phase = when {
            win != null -> "${GameState.colorName(win.first().color)}五连"
            st.isFull() -> "棋盘已满"
            manualBlackOpening && st.history.isEmpty() -> "请选黑棋首手"
            autoBusy -> "AI 正在计算${GameState.colorName(myColor)}"
            currentTurn() == myColor -> "等待 AI 落子"
            else -> "请录入对方（${GameState.colorName(currentTurn())}）"
        }
        return "第 ${st.history.size} 手 · AI 执$mine · $phase"
    }

    companion object {
        const val PREFS_NAME = "paper_gomoku"
        const val KEY_STATE = "game_state"
        const val KEY_MY_COLOR = "my_color"
        const val KEY_MANUAL_BLACK_OPENING = "manual_black_opening"

        /** 测试注入点；正式运行始终使用真实引擎与完整专业编排器。 */
        internal var engineFactory: (Context) -> GomokuEngine = { RapfiEngine(it) }
        internal var proRunnerFactory: (Context) -> ProAnalysisRunner = { RealProAnalysisRunner(ProAnalysisOrchestrator.create(it)) }

        internal fun resetFactoriesForTest() {
            engineFactory = { RapfiEngine(it) }
            proRunnerFactory = { RealProAnalysisRunner(ProAnalysisOrchestrator.create(it)) }
            EngineAssets.testReadyOverride = null
        }
    }
}