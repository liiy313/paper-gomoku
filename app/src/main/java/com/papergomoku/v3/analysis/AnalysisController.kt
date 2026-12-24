package com.papergomoku.v3.analysis

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.ProProgress
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.CoachReport
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ReviewReport
import com.papergomoku.service.CoachService
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class AnalysisSection(val label: String) {
    POSITION("局面分析"),
    REVIEW("棋局复盘"),
    COACH("AI 教练"),
}

data class AnalysisUiState(
    val rev: Int = 0,
    val cols: Int = GameState.DEFAULT_SIZE,
    val rows: Int = GameState.DEFAULT_SIZE,
    val stoneCount: Int = 0,
    val blackCount: Int = 0,
    val whiteCount: Int = 0,
    val analyzingColor: Int = GameState.BLACK,
    val tier: AnalysisTier = AnalysisTier.STANDARD,
    val engineReady: Boolean = false,
    val busy: Boolean = false,
    val progressStage: String = "",
    val progressDetail: String = "",
    val step: Int = 0,
    val total: Int = 0,
    val result: ProAnalysisResult? = null,
    val resultMatchesPosition: Boolean = false,
    val statusText: String = "准备就绪",
    val section: AnalysisSection = AnalysisSection.POSITION,
    val editing: Boolean = false,
    val editColor: Int = GameState.BLACK,
    val previewSnapshot: String? = null,
    val selectedReviewIndex: Int? = null,
    val review: ReviewReport? = null,
    val reviewMatchesPosition: Boolean = false,
    val reviewBusy: Boolean = false,
    val reviewProgressText: String = "",
    val reviewStep: Int = 0,
    val reviewTotal: Int = 0,
    val reviewStatusText: String = "",
    val coach: CoachReport? = null,
    val coachMatchesResult: Boolean = false,
    val coachBusy: Boolean = false,
    val coachStatusText: String = "",
    val focusTarget: Pair<Int, Int>? = null,
    val focusSeq: Int = 0,
    val focusZoom: Float = 1.9f,
    val viewportResetSeq: Int = 0,
    val noticeText: String? = null,
    val noticeSeq: Int = 0,
)

/** 包装 V2 ProAnalysisOrchestrator 的可注入接口；正式运行时直接委托，不改写算法。 */
internal interface AnalysisRunner {
    suspend fun analyze(
        state: GameState,
        tier: AnalysisTier,
        onProgress: (ProProgress) -> Unit,
        onPartial: (ProAnalysisResult) -> Unit,
    ): ProAnalysisResult
}

private class RealAnalysisRunner(
    private val orchestrator: ProAnalysisOrchestrator,
) : AnalysisRunner {
    override suspend fun analyze(
        state: GameState,
        tier: AnalysisTier,
        onProgress: (ProProgress) -> Unit,
        onPartial: (ProAnalysisResult) -> Unit,
    ): ProAnalysisResult = orchestrator.analyze(state, tier, onProgress, onPartial)
}

/**
 * V3 分析页状态与业务编排。
 *
 * 直接复用 V2 的 ProAnalysisOrchestrator / MoveEvaluator / ReviewService / CoachService /
 * ProStore / ProSettings / ModelCatalog：不重写棋力算法，不伪造进度、深度、节点、评分或模型参与状态。
 * 所有结果都保留原始来源字段；UI 只负责分层展示与折叠复杂数据。
 */
class AnalysisController(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val proSettings = ProSettings(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var analysisState: GameState = (ProStore.state() ?: GameState()).copyState()
    private var analyzingColor: Int = analysisState.toMove.takeIf { it == GameState.BLACK || it == GameState.WHITE }
        ?: proSettings.analyzeColor
    private var tier: AnalysisTier = proSettings.tier
    private var section: AnalysisSection = AnalysisSection.POSITION
    private var editing = false
    private var editColor = proSettings.entryColor

    private var result: ProAnalysisResult? = ProStore.result
    private var resultSnapshot: String? = if (result != null) analysisState.serialize() else null

    private var previewState: GameState? = null
    private var selectedReviewIndex: Int? = null
    private var review: ReviewReport? = ProStore.review
    private var reviewSnapshot: String? = ProStore.review?.takeIf { reviewMatches(analysisState, it) }?.let { analysisState.serialize() }

    private var coach: CoachReport? = ProStore.coach
    private var coachResultId: Long? = if (ProStore.coach != null && result != null) result?.id else null

    private var statusText = "准备就绪"
    private var reviewStatusText = ""
    private var coachStatusText = ""
    private var progressStage = ""
    private var progressDetail = ""
    private var step = 0
    private var total = 0
    private var reviewProgressText = ""
    private var reviewStep = 0
    private var reviewTotal = 0

    private var focusTarget: Pair<Int, Int>? = null
    private var focusSeq = 0
    private var focusZoom = 1.9f
    private var viewportResetSeq = 0
    private var noticeText: String? = null
    private var noticeSeq = 0

    private var analysisJob: Job? = null
    private var reviewJob: Job? = null
    private var coachJob: Job? = null
    private var requestId = 0
    private var reviewRequestId = 0
    private var coachRequestId = 0
    private var destroyed = false
    private var latestPartial: ProAnalysisResult? = null
    private var uiRev = 0

    var ui by mutableStateOf(buildUi())
        private set

    /** 供聊天核对「分析结果是否对应当前棋局」的只读副本。 */
    fun snapshotForChat(): GameState = analysisState.copyState()

    fun resultForChat(): ProAnalysisResult? =
        result?.takeIf { resultSnapshot == analysisState.serialize() }

    /** 当前用于棋盘绘制的局面：复盘中选中某一手时为该手之后的局面，否则为当前分析局面。 */
    fun boardState(): GameState = previewState ?: analysisState

    fun analysisPosition(): GameState = analysisState

    fun isBusy(): Boolean = analysisJob?.isActive == true || ui.busy

    fun dispose() {
        destroyed = true
        requestId++
        reviewRequestId++
        coachRequestId++
        analysisJob?.cancel()
        reviewJob?.cancel()
        coachJob?.cancel()
    }

    // ------------------------------------------------------------------ 同步与状态

    /** 从当前对局（MatchController -> ProStore）同步局面。分析进行中不打断。 */
    fun syncFromMatch() {
        if (isBusy() || reviewJob?.isActive == true || coachJob?.isActive == true) return
        val incoming = ProStore.state() ?: return
        val same = incoming.serialize() == analysisState.serialize()
        if (same) {
            // 同一局面下，V2 页面可能更新了分析/教练结果。
            val incomingResult = ProStore.result
            if (incomingResult != null && incomingResult.id != result?.id) {
                result = incomingResult
                resultSnapshot = analysisState.serialize()
                coach = ProStore.coach
                coachResultId = if (coach != null) incomingResult.id else null
                publish()
            }
            return
        }
        analysisState = incoming.copyState()
        analyzingColor = analysisState.toMove.takeIf { it == GameState.BLACK || it == GameState.WHITE }
            ?: proSettings.analyzeColor
        analysisState.toMove = analyzingColor
        previewState = null
        selectedReviewIndex = null
        editing = false
        result = ProStore.result
        resultSnapshot = if (result != null) analysisState.serialize() else null
        val incomingReview = ProStore.review
        review = incomingReview?.takeIf { reviewMatches(analysisState, it) }
        reviewSnapshot = if (review != null) analysisState.serialize() else null
        coach = ProStore.coach
        coachResultId = if (coach != null && result != null) result?.id else null
        statusText = if (result != null) "已同步当前对局分析结果" else "已同步当前对局局面"
        publish()
    }

    /** V2 独立页面返回后，从 ProStore 接收更新后的结果与待定位坐标。 */
    fun syncFromStoreAfterLegacy() {
        if (isBusy()) return
        val pending = ProStore.pendingFocus
        if (pending != null) {
            ProStore.pendingFocus = null
            if (analysisState.inBoard(pending.first, pending.second)) {
                previewState = null
                selectedReviewIndex = null
                section = AnalysisSection.POSITION
                focus(pending)
            }
        }
        val incoming = ProStore.state() ?: return
        val same = incoming.serialize() == analysisState.serialize()
        if (!same) {
            analysisState = incoming.copyState()
            analyzingColor = analysisState.toMove.takeIf { it == GameState.BLACK || it == GameState.WHITE }
                ?: proSettings.analyzeColor
            previewState = null
            selectedReviewIndex = null
            editing = false
        }
        result = ProStore.result
        resultSnapshot = if (result != null) analysisState.serialize() else null
        val incomingReview = ProStore.review
        review = incomingReview?.takeIf { reviewMatches(analysisState, it) }
        reviewSnapshot = if (review != null) analysisState.serialize() else null
        coach = ProStore.coach
        coachResultId = if (coach != null && result != null) result?.id else null
        publish()
    }

    /** 把当前分析局面与结果同步给 ProStore，供 V2 既有页面继续使用。 */
    fun syncToStore() {
        val copy = analysisState.copyState()
        copy.toMove = analyzingColor
        ProStore.updateBoard(copy)
        ProStore.result = if (resultSnapshot == analysisState.serialize()) result else null
        ProStore.review = if (reviewSnapshot == analysisState.serialize()) review else null
        ProStore.coach = if (resultSnapshot == analysisState.serialize() && coachResultId == result?.id) coach else null
    }

    fun selectSection(target: AnalysisSection) {
        if (editing && target != AnalysisSection.POSITION) editing = false
        // 离开复盘分区时回到当前棋局，避免局面分析/教练讲解看到的是历史预览棋盘。
        if (target != AnalysisSection.REVIEW && previewState != null) {
            previewState = null
            selectedReviewIndex = null
            focusTarget = null
            focusSeq++
        }
        section = target
        publish()
    }

    fun setAnalyzingColor(color: Int) {
        if (color != GameState.BLACK && color != GameState.WHITE) return
        if (isBusy()) {
            note("分析进行中，请先停止再切换分析方")
            return
        }
        if (analyzingColor == color) return
        analyzingColor = color
        proSettings.analyzeColor = color
        analysisState.toMove = color
        previewState = null
        selectedReviewIndex = null
        result = null
        resultSnapshot = null
        coach = null
        coachResultId = null
        ProStore.result = null
        ProStore.coach = null
        ProStore.updateBoard(analysisState.copyState().apply { toMove = color })
        statusText = "分析方已切换为${GameState.colorName(color)}，候选与胜率需重新分析"
        publish()
    }

    fun setTier(newTier: AnalysisTier) {
        tier = newTier
        proSettings.tier = newTier
        statusText = "分析档位已设为 ${newTier.label}（${newTier.targetHint}），重新分析后生效"
        publish()
    }

    // ------------------------------------------------------------------ 局面编辑

    fun toggleEditing() {
        if (isBusy() || reviewJob?.isActive == true || coachJob?.isActive == true) {
            note("当前有任务进行中，请先停止")
            return
        }
        editing = !editing
        if (editing) {
            section = AnalysisSection.POSITION
            editColor = GameState.opponent(analysisState.lastMove()?.color ?: GameState.opponent(analyzingColor))
            statusText = "摆棋模式：点空位落子，长按棋子移除（仅改分析局面，不改对局存档）"
        } else {
            statusText = "已退出摆棋模式"
        }
        publish()
    }

    fun setEditColor(color: Int) {
        if (color == GameState.BLACK || color == GameState.WHITE) {
            editColor = color
            publish()
        }
    }

    fun onBoardTapped(x: Int, y: Int): Boolean {
        if (!editing) return false
        if (!analysisState.inBoard(x, y)) return false
        if (analysisState.stoneAt(x, y) != GameState.EMPTY) return false
        if (!analysisState.place(x, y, editColor)) return false
        editColor = GameState.opponent(editColor)
        finishBoardEdit()
        return true
    }

    /**
     * 长按放大镜是明确的精准落子手势：即使用户尚未先点「摆棋」，也不能显示“松手落子”后静默拒绝。
     * 自动进入摆棋状态，再沿用同一套合法空点、轮换编辑色和结果失效逻辑。
     */
    fun onPrecisionPlace(x: Int, y: Int): Boolean {
        if (isBusy() || reviewJob?.isActive == true || coachJob?.isActive == true) {
            note("当前有任务进行中，请先停止再摆棋")
            return false
        }
        if (!editing) toggleEditing()
        return onBoardTapped(x, y)
    }

    fun onStoneLongPressed(x: Int, y: Int): Boolean {
        if (!editing) return false
        if (!analysisState.removeAt(x, y)) return false
        finishBoardEdit()
        return true
    }

    fun undoEdit() {
        if (!editing) return
        val removed = analysisState.undo() ?: return
        editColor = removed.color
        finishBoardEdit()
    }

    fun clearBoard() {
        if (!editing) return
        analysisState.clear()
        analysisState.toMove = analyzingColor
        finishBoardEdit()
    }

    private fun finishBoardEdit() {
        analysisState.toMove = analyzingColor
        previewState = null
        selectedReviewIndex = null
        result = null
        resultSnapshot = null
        review = null
        reviewSnapshot = null
        coach = null
        coachResultId = null
        ProStore.clearAnalysisForBoardChange()
        ProStore.updateBoard(analysisState.copyState().apply { toMove = analyzingColor })
        statusText = "分析局面已修改：${analysisState.cols}×${analysisState.rows} · ${analysisState.history.size} 手，等待重新分析"
        publish()
    }

    // ------------------------------------------------------------------ 局面分析

    fun startAnalysis() {
        if (isBusy()) return
        val copy = analysisState.copyState().apply { toMove = analyzingColor }
        val snapshot = copy.serialize()
        if (copy.findWinLine() != null) {
            statusText = "棋局已经出现五连，不再分析推荐落点；请回退或摆棋修改。"
            note(statusText)
            return
        }
        if (copy.isFull()) {
            statusText = "棋盘已满，没有可分析落点。"
            note(statusText)
            return
        }
        val ready = EngineAssets.hasValidAssets(appContext)
        if (!ready) {
            statusText = "Rapfi 离线资源尚未下载/校验，无法运行主力引擎分析。"
            note(statusText)
            publish()
            return
        }
        editing = false
        previewState = null
        selectedReviewIndex = null
        section = AnalysisSection.POSITION
        val id = ++requestId
        analysisJob?.cancel()
        latestPartial = null
        result = null
        resultSnapshot = null
        coach = null
        coachResultId = null
        ProStore.result = null
        ProStore.coach = null
        progressStage = "准备分析"
        progressDetail = "${copy.cols}×${copy.rows} · 分析${GameState.colorName(analyzingColor)} · ${tier.label}（${tier.targetHint}）"
        step = 0
        total = 0
        statusText = progressDetail
        publish()

        val runner = runnerFactory(appContext)
        val requestTier = tier
        analysisJob = scope.launch {
            try {
                val finalResult = runner.analyze(
                    state = copy,
                    tier = requestTier,
                    onProgress = { p ->
                        mainHandler.post {
                            if (!destroyed && id == requestId) {
                                progressStage = p.stage
                                progressDetail = p.detail
                                step = p.step
                                total = p.totalSteps
                                statusText = "[${p.stage}] ${p.detail}（${p.step}/${p.totalSteps}）"
                                publish()
                            }
                        }
                    },
                    onPartial = { partial ->
                        mainHandler.post {
                            if (!destroyed && id == requestId) {
                                latestPartial = partial
                                result = partial
                                resultSnapshot = snapshot
                                ProStore.result = partial
                                publish()
                            }
                        }
                    },
                )
                if (destroyed || id != requestId) return@launch
                result = finalResult
                resultSnapshot = snapshot
                ProStore.result = finalResult
                statusText = "分析完成：${finalResult.tier.label} · ${finalResult.elapsedMsTotal}ms"
                publish()
            } catch (e: CancellationException) {
                if (destroyed || id != requestId) return@launch
                val partial = latestPartial
                if (partial != null) {
                    val stopped = partial.copy(partial = true, cancelled = true)
                    result = stopped
                    resultSnapshot = snapshot
                    ProStore.result = stopped
                    statusText = "已停止：保留已完成的部分结果（可能不完整）"
                } else {
                    statusText = "已停止：尚未得到结果"
                }
                publish()
            } catch (e: Exception) {
                if (destroyed || id != requestId) return@launch
                statusText = "分析失败：${e.message ?: "未知错误"}"
                note(statusText)
                publish()
            } finally {
                if (!destroyed && id == requestId) {
                    analysisJob = null
                    publish()
                }
            }
        }
    }

    fun stopAnalysis() {
        if (analysisJob?.isActive == true) {
            statusText = "正在停止，保留已完成的部分结果…"
            publish()
            analysisJob?.cancel()
        }
    }

    fun focusCandidate(candidate: CandidateInfo) {
        if (!analysisState.inBoard(candidate.x, candidate.y)) return
        if (previewState != null) {
            previewState = null
            selectedReviewIndex = null
        }
        section = AnalysisSection.POSITION
        focus(candidate.x to candidate.y)
    }

    fun focusPoint(x: Int, y: Int) {
        if (!analysisState.inBoard(x, y)) return
        if (previewState != null && boardState().inBoard(x, y)) {
            previewState = null
            selectedReviewIndex = null
        }
        if (section != AnalysisSection.REVIEW) section = AnalysisSection.POSITION
        focus(x to y)
    }

    private fun focus(target: Pair<Int, Int>) {
        focusTarget = target
        focusZoom = 1.9f
        focusSeq++
        noticeText = "已定位到 ${com.papergomoku.model.Coord.name(target.first, target.second)}"
        noticeSeq++
        publish()
    }

    fun resetViewport() {
        viewportResetSeq++
        publish()
    }

    // ------------------------------------------------------------------ 棋局复盘

    fun startReview() {
        if (reviewJob?.isActive == true) return
        if (analysisState.history.isEmpty()) {
            reviewStatusText = "当前棋盘还没有棋子，无法复盘。"
            note(reviewStatusText)
            return
        }
        val copy = analysisState.copyState()
        val snapshot = copy.serialize()
        val id = ++reviewRequestId
        reviewJob?.cancel()
        previewState = null
        selectedReviewIndex = null
        review = null
        reviewSnapshot = null
        reviewStep = 0
        reviewTotal = copy.history.size
        reviewProgressText = "准备复盘 ${copy.history.size} 手…"
        reviewStatusText = reviewProgressText
        publish()

        val service = reviewFactory(appContext, EngineAssets.hasValidAssets(appContext))
        reviewJob = scope.launch {
            try {
                val report = service.generate(
                    state = copy,
                    onProgress = { current, totalCount, msg ->
                        mainHandler.post {
                            if (!destroyed && id == reviewRequestId) {
                                reviewStep = current
                                reviewTotal = totalCount
                                reviewProgressText = "($current/$totalCount) $msg"
                                reviewStatusText = reviewProgressText
                                publish()
                            }
                        }
                    },
                    allowLlm = true,
                )
                if (destroyed || id != reviewRequestId) return@launch
                review = report
                reviewSnapshot = snapshot
                ProStore.review = report
                reviewStatusText = "复盘完成：共 ${report.totalMoves} 手；" +
                    if (report.engineUsed) "逐手重建历史局面并调用 Rapfi" else "引擎未参与，仅棋型初筛（可信度低）"
                publish()
            } catch (e: CancellationException) {
                if (destroyed || id != reviewRequestId) return@launch
                reviewStatusText = "已停止复盘。"
                publish()
            } catch (e: Exception) {
                if (destroyed || id != reviewRequestId) return@launch
                reviewStatusText = "复盘失败：${e.message ?: "未知错误"}"
                note(reviewStatusText)
                publish()
            } finally {
                if (!destroyed && id == reviewRequestId) {
                    reviewJob = null
                    publish()
                }
            }
        }
    }

    fun stopReview() {
        if (reviewJob?.isActive == true) {
            reviewStatusText = "正在停止复盘…"
            publish()
            reviewJob?.cancel()
        }
    }

    fun selectReviewMove(index: Int) {
        val report = review ?: return
        val move = report.moves.firstOrNull { it.index == index } ?: return
        val history = analysisState.history
        if (index !in history.indices) return
        val prefix = GameState(analysisState.cols, analysisState.rows)
        for (i in 0..index) {
            val m = history[i]
            prefix.place(m.x, m.y, m.color)
        }
        prefix.toMove = GameState.opponent(move.moverColor)
        previewState = prefix
        selectedReviewIndex = index
        editing = false
        focusTarget = move.x to move.y
        // 复盘逐手查看保持全局 100% 视图，只用焦点环标出该手，避免自动放大丢掉整盘上下文。
        focusZoom = 1f
        focusSeq++
        publish()
    }

    fun returnToCurrentPosition() {
        previewState = null
        selectedReviewIndex = null
        focusTarget = null
        focusSeq++
        publish()
    }

    /** 从复盘中的某一手之后继续分析：把当前局面切为该历史前缀并立即真实分析。 */
    fun continueFromReview(index: Int) {
        val report = review ?: return
        if (report.moves.none { it.index == index }) return
        val history = analysisState.history
        if (index !in history.indices) return
        val prefix = GameState(analysisState.cols, analysisState.rows)
        for (i in 0..index) {
            val m = history[i]
            prefix.place(m.x, m.y, m.color)
        }
        val nextColor = GameState.opponent(history[index].color)
        prefix.toMove = nextColor
        analysisState = prefix
        analyzingColor = nextColor
        proSettings.analyzeColor = nextColor
        analysisState.toMove = nextColor
        previewState = null
        selectedReviewIndex = null
        editing = false
        result = null
        resultSnapshot = null
        review = null
        reviewSnapshot = null
        coach = null
        coachResultId = null
        ProStore.clearAnalysisForBoardChange()
        ProStore.updateBoard(analysisState.copyState().apply { toMove = nextColor })
        section = AnalysisSection.POSITION
        statusText = "已回到第 ${index + 1} 手后的局面，继续分析"
        publish()
        startAnalysis()
    }

    // ------------------------------------------------------------------ AI 教练

    fun generateCoach() {
        if (coachJob?.isActive == true) return
        val activeResult = result?.takeIf { resultSnapshot == analysisState.serialize() }
        if (activeResult == null) {
            coachStatusText = "尚未生成当前局面的分析结果：请先在「局面分析」完成分析。"
            note(coachStatusText)
            return
        }
        val id = ++coachRequestId
        coachJob?.cancel()
        coach = null
        coachResultId = null
        coachStatusText = "正在组织战术讲解…"
        publish()

        val service = coachFactory(appContext)
        val copy = analysisState.copyState().apply { toMove = analyzingColor }
        coachJob = scope.launch {
            try {
                val report = service.generate(copy, activeResult.copy(llmOpinions = activeResult.llmOpinions)) { msg ->
                    mainHandler.post {
                        if (!destroyed && id == coachRequestId) {
                            coachStatusText = msg
                            publish()
                        }
                    }
                }
                if (destroyed || id != coachRequestId) return@launch
                coach = report
                coachResultId = activeResult.id
                ProStore.coach = report
                coachStatusText = "教练报告已生成：${report.generatedBy}"
                publish()
            } catch (e: CancellationException) {
                if (destroyed || id != coachRequestId) return@launch
                coachStatusText = "已停止教练讲解。"
                publish()
            } catch (e: Exception) {
                if (destroyed || id != coachRequestId) return@launch
                coachStatusText = "教练讲解生成失败：${e.message ?: "未知错误"}"
                note(coachStatusText)
                publish()
            } finally {
                if (!destroyed && id == coachRequestId) {
                    coachJob = null
                    publish()
                }
            }
        }
    }

    fun stopCoach() {
        if (coachJob?.isActive == true) {
            coachStatusText = "正在停止本地模型推理…"
            publish()
            coachJob?.cancel()
        }
    }

    // ------------------------------------------------------------------ 提示

    fun clearNotice(seq: Int) {
        if (seq == noticeSeq) {
            noticeText = null
            publish()
        }
    }

    fun clearStatusNote() {
        statusText = ""
        publish()
    }

    private fun note(text: String) {
        noticeText = text
        noticeSeq++
        publish()
    }

    private fun reviewMatches(state: GameState, report: ReviewReport): Boolean =
        report.cols == state.cols && report.rows == state.rows && report.totalMoves == state.history.size

    private fun buildUi(): AnalysisUiState {
        val board = previewState ?: analysisState
        val snap = analysisState.serialize()
        val resultOk = result != null && resultSnapshot == snap
        val reviewOk = review != null && reviewSnapshot == snap
        return AnalysisUiState(
            rev = uiRev,
            cols = board.cols,
            rows = board.rows,
            stoneCount = board.history.size,
            blackCount = board.history.count { it.color == GameState.BLACK },
            whiteCount = board.history.count { it.color == GameState.WHITE },
            analyzingColor = analyzingColor,
            tier = tier,
            engineReady = EngineAssets.hasValidAssets(appContext),
            busy = analysisJob?.isActive == true,
            progressStage = progressStage,
            progressDetail = progressDetail,
            step = step,
            total = total,
            result = result,
            resultMatchesPosition = resultOk,
            statusText = statusText,
            section = section,
            editing = editing,
            editColor = editColor,
            previewSnapshot = previewState?.serialize(),
            selectedReviewIndex = selectedReviewIndex,
            review = review,
            reviewMatchesPosition = reviewOk,
            reviewBusy = reviewJob?.isActive == true,
            reviewProgressText = reviewProgressText,
            reviewStep = reviewStep,
            reviewTotal = reviewTotal,
            reviewStatusText = reviewStatusText,
            coach = coach,
            coachMatchesResult = coach != null && resultOk && coachResultId == result?.id,
            coachBusy = coachJob?.isActive == true,
            coachStatusText = coachStatusText,
            focusTarget = focusTarget,
            focusSeq = focusSeq,
            focusZoom = focusZoom,
            viewportResetSeq = viewportResetSeq,
            noticeText = noticeText,
            noticeSeq = noticeSeq,
        )
    }

    private fun publish() {
        uiRev++
        ui = buildUi()
    }

    companion object {
        internal var runnerFactory: (Context) -> AnalysisRunner = { ctx ->
            RealAnalysisRunner(ProAnalysisOrchestrator.create(ctx))
        }

        internal var reviewFactory: (Context, Boolean) -> ReviewService = { ctx, ready ->
            ReviewService(
                evaluator = MoveEvaluator(RapfiEngine(ctx), ready),
                llmRunner = LlamaCli(ctx),
                modelManager = ModelDownloadManager(ctx),
                settings = ProSettings(ctx),
                snapshotProvider = { SystemMonitor.snapshot(ctx) },
            )
        }

        internal var coachFactory: (Context) -> CoachService = { ctx ->
            CoachService(
                LlamaCli(ctx),
                ModelDownloadManager(ctx),
                ProSettings(ctx),
                { SystemMonitor.snapshot(ctx) },
            )
        }

        internal fun resetFactoriesForTest() {
            runnerFactory = { ctx -> RealAnalysisRunner(ProAnalysisOrchestrator.create(ctx)) }
            reviewFactory = { ctx, ready ->
                ReviewService(
                    evaluator = MoveEvaluator(RapfiEngine(ctx), ready),
                    llmRunner = LlamaCli(ctx),
                    modelManager = ModelDownloadManager(ctx),
                    settings = ProSettings(ctx),
                    snapshotProvider = { SystemMonitor.snapshot(ctx) },
                )
            }
            coachFactory = { ctx ->
                CoachService(
                    LlamaCli(ctx),
                    ModelDownloadManager(ctx),
                    ProSettings(ctx),
                    { SystemMonitor.snapshot(ctx) },
                )
            }
        }

        internal fun evaluatorWith(context: Context, binary: java.io.File?, ready: Boolean): MoveEvaluator {
            val engine: GomokuEngine = if (binary != null) {
                RapfiEngine(context, binaryOverride = binary, engineDirOverride = EngineAssets.engineDir(context))
            } else {
                RapfiEngine(context)
            }
            return MoveEvaluator(engine, ready)
        }
    }
}