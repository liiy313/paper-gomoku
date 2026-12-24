package com.papergomoku

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProProgress
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.Coord
import com.papergomoku.model.EngineOpinion
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.Strength
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.WinRateEstimate
import com.papergomoku.service.CoachService
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.analysis.AnalysisRunner
import com.papergomoku.v3.analysis.AnalysisSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * M3 分析控制器单测（Robolectric，非真机）：
 * 验证真实进度透传、取消保留部分结果、摆棋与输入边界、复盘回到指定局面继续分析、教练回退与 ProStore 同步。
 * 引擎/模型边界用可注入 Fake 或 V2 真实 ReviewService + 确定性 FakeEngine；真实三引擎与三模型由真实集成测试覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class AnalysisControllerTest {

    private lateinit var app: Application
    private var controller: AnalysisController? = null
    private var scope: CoroutineScope? = null
    private lateinit var fakeRunner: FakeRunner
    private lateinit var fakeEngine: ConstantEngine

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
        ProStore.updateBoard(GameState(15, 15))
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        ProStore.liveReview = null
        ProStore.liveReviewLabel = ""
        fakeRunner = FakeRunner()
        fakeEngine = ConstantEngine()
        EngineAssets.testReadyOverride = true
        AnalysisController.resetFactoriesForTest()
        AnalysisController.runnerFactory = { fakeRunner }
        AnalysisController.reviewFactory = { ctx, ready ->
            ReviewService(
                evaluator = MoveEvaluator(fakeEngine, ready),
                llmRunner = null,
                modelManager = null,
                settings = null,
                snapshotProvider = null,
            )
        }
        AnalysisController.coachFactory = { ctx ->
            CoachService(
                com.papergomoku.llm.LlamaCli(ctx),
                com.papergomoku.llm.ModelDownloadManager(ctx),
                ProSettings(ctx),
                { com.papergomoku.system.SystemSnapshot(3200, 8000, false, 30.0, 80, true, false, 8) },
            )
        }
    }

    @After
    fun tearDown() {
        controller?.dispose()
        scope?.cancel()
        AnalysisController.resetFactoriesForTest()
        EngineAssets.testReadyOverride = null
    }

    private fun newController(): AnalysisController {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        return AnalysisController(app, s).also { controller = it }
    }

    private fun waitFor(message: String, timeoutMs: Long = 4_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(message, condition())
    }

    private fun sampleResult(
        state: GameState,
        tier: AnalysisTier,
        x: Int = 7,
        y: Int = 7,
        partial: Boolean = false,
        cancelled: Boolean = false,
    ): ProAnalysisResult {
        val color = state.toMove
        val candidates = listOf(
            CandidateInfo(
                x = x, y = y, rank = 1, color = color,
                sources = listOf("Rapfi 0.44.01"), evalText = "+120", score = 120.0,
                depth = 12, nodes = 12_000, explanation = "真实引擎首选（测试数据）",
            ),
            CandidateInfo(
                x = (x + 1).coerceAtMost(state.cols - 1), y = y, rank = 2, color = color,
                sources = listOf("Rapfi 0.44.01"), evalText = "+80", score = 80.0,
                explanation = "第二候选（测试数据）",
            ),
        )
        return ProAnalysisResult(
            id = System.nanoTime(),
            cols = state.cols,
            rows = state.rows,
            analyzingColor = color,
            tier = tier,
            createdAt = System.currentTimeMillis(),
            candidates = candidates,
            engineOpinions = listOf(
                EngineOpinion("rapfi", "Rapfi", "0.44.01", "主力", true, true, x, y, 120.0, "+120", 12, 12_000, 1200, 300, "真实测试"),
                EngineOpinion("pentazen", "PentaZen15", "1.0", "验证", true, true, x, y, 100.0, "+100", 8, 8000, 900, 250, "一致"),
                EngineOpinion("blupig", "Blupig", "1.0", "补充", true, false, note = "测试未参与"),
            ),
            divergence = false,
            divergenceNote = "测试：参与引擎首选一致",
            verificationNotes = listOf("复核通过"),
            threats = ThreatDetector.analyze(state.cols, state.rows, state.stones(), color),
            advantageColor = color,
            advantageText = "${GameState.colorName(color)}略优（测试）",
            evalText = "+120",
            winRate = WinRateEstimate(52, 76, 24, 48, null, "低（未校准）", false, "测试估算依据"),
            llmOpinions = listOf(
                LlmOpinion("主力解释", "qwen", "Qwen2.5-1.5B", false, error = "未参与：测试档位不调用"),
            ),
            stageNotes = listOf("主搜索完成"),
            elapsedMsTotal = 321,
            resourceNote = "测试资源充足",
            partial = partial,
            cancelled = cancelled,
        )
    }

    private class FakeRunner : AnalysisRunner {
        data class Call(val state: GameState, val tier: AnalysisTier)
        val calls = ArrayList<Call>()
        var handler: suspend (GameState, AnalysisTier, (ProProgress) -> Unit, (ProAnalysisResult) -> Unit) -> ProAnalysisResult =
            { _, _, _, _ -> throw IllegalStateException("FakeRunner handler not configured") }

        override suspend fun analyze(
            state: GameState,
            tier: AnalysisTier,
            onProgress: (ProProgress) -> Unit,
            onPartial: (ProAnalysisResult) -> Unit,
        ): ProAnalysisResult {
            calls.add(Call(state.copyState(), tier))
            return handler(state, tier, onProgress, onPartial)
        }
    }

    private class ConstantEngine : GomokuEngine {
        val requests = ArrayList<AnalysisRequest>()
        override suspend fun analyze(
            request: AnalysisRequest,
            onProgress: (Int, Int) -> Unit,
        ): Recommendation {
            requests.add(request)
            val x = if (request.banned.none { it.first == 7 && it.second == 7 }) 7 else 8
            val y = if (request.banned.none { it.first == 7 && it.second == 7 }) 7 else 8
            return Recommendation(x, y, request.analyzingColor, Strength.EASY, 12, "+120", 1, false)
        }
    }

    @Test
    fun analysisStreamsRealProgressPartialAndStopKeepsPartial() {
        val c = newController()
        val gate = CompletableDeferred<Unit>()
        val partial = sampleResult(GameState(15, 15), AnalysisTier.HIGH, partial = true)
        fakeRunner.handler = { state, tier, onProgress, onPartial ->
            onProgress(ProProgress("主引擎搜索", "Rapfi 正在搜索 15×15", 1, 3))
            onPartial(partial)
            gate.await()
            sampleResult(state, tier)
        }
        c.startAnalysis()
        waitFor("应进入真实进度阶段") { c.ui.busy && c.ui.step == 1 && c.ui.total == 3 }
        assertTrue(c.ui.statusText.contains("主引擎搜索"))
        waitFor("部分结果应到达 UI 与 ProStore") { c.ui.result?.partial == true && ProStore.result?.partial == true }
        assertEquals(1, fakeRunner.calls.size)
        assertEquals(15, fakeRunner.calls[0].state.cols)
        assertEquals(AnalysisTier.STANDARD, fakeRunner.calls[0].tier)

        c.stopAnalysis()
        waitFor("停止后应退出 busy 并保留部分结果") { !c.ui.busy }
        val stopped = c.ui.result
        assertNotNull(stopped)
        assertTrue("停止后结果必须带 cancelled 标记", stopped!!.cancelled)
        assertTrue("取消结果不得伪造为最终完成", c.ui.statusText.contains("停止"))
        assertEquals(false, c.ui.busy)
    }

    @Test
    fun analyzeColorAndTierContractClearStaleResultWithoutTouchingRules() {
        val c = newController()
        c.selectSection(AnalysisSection.POSITION)
        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.startAnalysis()
        waitFor("首次分析完成") { !c.ui.busy && c.ui.result != null && c.ui.resultMatchesPosition }
        assertFalse(c.ui.result!!.partial)
        assertEquals(GameState.BLACK, c.ui.analyzingColor)

        c.setAnalyzingColor(GameState.WHITE)
        assertNull("切换分析方必须清除旧结果，避免把黑方分析套在白方上", c.ui.result)
        assertEquals(GameState.WHITE, c.analysisPosition().toMove)
        assertFalse(c.ui.resultMatchesPosition)

        c.setTier(AnalysisTier.EXTRA_HIGH)
        assertEquals(AnalysisTier.EXTRA_HIGH, c.ui.tier)
        assertTrue(ProSettings(app).tier == AnalysisTier.EXTRA_HIGH)
        c.startAnalysis()
        waitFor("新档位分析完成") { !c.ui.busy && c.ui.result != null }
        assertEquals(AnalysisTier.EXTRA_HIGH, fakeRunner.calls.last().tier)
    }

    @Test
    fun editModePlacesRemovesUndoClearAndClearsStaleAnalysis() {
        val c = newController()
        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.startAnalysis()
        waitFor("初始分析完成") { c.ui.result != null && !c.ui.busy }
        assertNotNull(c.ui.result)

        c.toggleEditing()
        assertTrue(c.ui.editing)
        c.setEditColor(GameState.BLACK)
        assertTrue(c.onBoardTapped(7, 7))
        assertTrue("落子后等待黑棋颜色应自动切换给白棋", c.ui.editColor == GameState.WHITE)
        assertTrue(c.onBoardTapped(8, 8))
        assertEquals(2, c.ui.stoneCount)
        assertNull("摆棋后旧分析必须失效", c.ui.result)
        assertNull(ProStore.result)
        assertEquals(2, ProStore.state()?.history?.size)

        assertFalse("已有棋子的交点不能重复落子", c.onBoardTapped(7, 7))
        assertTrue("长按可移除纠错", c.onStoneLongPressed(7, 7))
        assertEquals(1, c.ui.stoneCount)
        assertEquals(0, c.ui.blackCount)
        assertEquals(1, c.ui.whiteCount)

        c.undoEdit()
        assertEquals(0, c.ui.stoneCount)
        assertTrue(c.onBoardTapped(5, 5))
        c.clearBoard()
        assertEquals(0, c.ui.stoneCount)
        assertTrue(ProStore.state()!!.history.isEmpty())
        assertEquals("清空只改分析局面，不改棋盘尺寸", 15, c.ui.cols)
    }

    @Test
    fun precisionLongPressEntersEditingAndActuallyPlacesWithoutExtraTap() {
        val c = newController()
        assertFalse(c.ui.editing)

        assertTrue(c.onPrecisionPlace(7, 7))

        assertTrue(c.ui.editing)
        assertEquals(1, c.ui.stoneCount)
        assertEquals(1, ProStore.state()?.history?.size)
        assertFalse("同一占用点不能重复提交", c.onPrecisionPlace(7, 7))
        assertEquals(1, c.ui.stoneCount)
    }

    @Test
    fun reviewSelectsMoveReturnsToHistoricalPositionAndContinuesRealAnalysis() {
        val c = newController()
        assertEquals("准备就绪", c.ui.statusText)
        val board = GameState(15, 15)
        board.place(7, 7, GameState.BLACK)
        board.place(8, 8, GameState.WHITE)
        board.place(7, 8, GameState.BLACK)
        board.toMove = GameState.WHITE
        ProStore.updateBoard(board)
        c.syncFromMatch()
        assertEquals(3, c.ui.stoneCount)

        c.startReview()
        waitFor("复盘完成") { !c.ui.reviewBusy && c.ui.review != null }
        val report = c.ui.review!!
        assertEquals(3, report.totalMoves)
        assertTrue(report.engineUsed)
        assertEquals(3, fakeEngine.requests.size)

        c.selectReviewMove(1)
        assertEquals(1, c.ui.selectedReviewIndex)
        assertEquals("预览应只包含第 2 手后的局面", 2, c.boardState().history.size)
        assertEquals("第 2 手由白方落下，下一手应为黑方", GameState.BLACK, c.boardState().toMove)
        assertEquals("复盘中选中的第 2 手落点应设为焦点", 8 to 8, c.ui.focusTarget)

        fakeRunner.calls.clear()
        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.continueFromReview(1)
        assertNull(c.ui.selectedReviewIndex)
        assertEquals(AnalysisSection.POSITION, c.ui.section)
        waitFor("从历史局面自动开始真实分析并完成") { !c.ui.busy && c.ui.result != null }
        val analyzed = fakeRunner.calls.last().state
        assertEquals("继续分析的局面必须截断到第 2 手后", 2, analyzed.history.size)
        assertEquals(GameState.BLACK, analyzed.toMove)
        assertEquals(2, c.analysisPosition().history.size)
        assertEquals(2, ProStore.state()!!.history.size)
    }

    @Test
    fun coachUsesDeterministicFallbackWhenNoLocalModelAndStoresReport() {
        val c = newController()
        c.toggleEditing()
        c.setEditColor(GameState.BLACK)
        c.onBoardTapped(7, 7)
        c.toggleEditing()
        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.startAnalysis()
        waitFor("分析完成") { !c.ui.busy && c.ui.result != null }
        c.selectSection(AnalysisSection.COACH)
        c.generateCoach()
        waitFor("教练报告生成") { !c.ui.coachBusy && c.ui.coachMatchesResult }
        val report = c.ui.coach
        assertNotNull(report)
        assertTrue("无本地模型时必须明确标注未调用模型", report!!.generatedBy.contains("未调用语言模型") || report.generatedBy.contains("确定性"))
        assertTrue("教练必须说明为什么推荐", report.text.contains("为什么推荐"))
        assertTrue("教练必须包含对手反击或改进建议", report.text.contains("对手") || report.text.contains("反击"))
        assertNotNull(ProStore.coach)
    }

    @Test
    fun syncFromMatchKeepsAnalysisResultOnlyForSamePosition() {
        val c = newController()
        val board = GameState(15, 15)
        board.place(7, 7, GameState.BLACK)
        board.toMove = GameState.WHITE
        ProStore.updateBoard(board)
        c.syncFromMatch()
        assertEquals(1, c.ui.stoneCount)
        assertEquals(GameState.WHITE, c.ui.analyzingColor)

        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.startAnalysis()
        waitFor("分析完成") { c.ui.result != null && !c.ui.busy }
        c.syncFromMatch()
        assertNotNull("同一局面重复同步不应丢弃真实分析结果", c.ui.result)

        val next = board.copyState()
        next.place(8, 8, GameState.WHITE)
        next.toMove = GameState.BLACK
        ProStore.updateBoard(next)
        c.syncFromMatch()
        assertEquals(2, c.ui.stoneCount)
        assertEquals(GameState.BLACK, c.ui.analyzingColor)
    }

    @Test
    fun syncToStoreExportsAnalysisBoardForLegacyV2Pages() {
        val c = newController()
        c.toggleEditing()
        c.setEditColor(GameState.BLACK)
        c.onBoardTapped(4, 4)
        c.toggleEditing()
        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.startAnalysis()
        waitFor("分析完成") { c.ui.result != null && !c.ui.busy }
        c.syncToStore()
        val exported = ProStore.state()
        assertNotNull(exported)
        assertEquals(1, exported!!.history.size)
        assertNotNull("ProStore.result 应可供 V2 页面直接展示", ProStore.result)
    }

    @Test
    fun emptyBoardReviewExplainsWithoutFabricatingReport() {
        val c = newController()
        ProStore.updateBoard(GameState(15, 15))
        c.syncFromMatch()
        c.startReview()
        assertNull(c.ui.review)
        assertFalse(c.ui.reviewBusy)
        assertTrue(c.ui.reviewStatusText.contains("还没有棋子"))
    }

    @Test
    fun analysisResultModelCarriesRealUncalibratedWinRateDisclaimer() {
        val c = newController()
        fakeRunner.handler = { state, tier, _, _ -> sampleResult(state, tier) }
        c.startAnalysis()
        waitFor("分析完成") { c.ui.result != null && !c.ui.busy }
        val w = c.ui.result!!.winRate
        assertNotNull(w)
        assertFalse(w!!.calibrated)
        assertTrue(w.shortText().contains("未校准估算"))
        assertTrue(w.shortText().contains("低可信度"))
    }

}
