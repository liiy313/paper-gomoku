package com.papergomoku

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.EngineException
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProProgress
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.Strength
import com.papergomoku.settings.ProSettings
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.WinRateEstimate
import com.papergomoku.service.ProStore
import com.papergomoku.v3.match.BoardViewport
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.match.MessageTone
import com.papergomoku.v3.match.ProAnalysisRunner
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
 * V3 对局控制器（Robolectric 单元测试，非真机）：
 * 以可注入的 FakeEngine / FakeRunner 验证 V3 编排逻辑对 V2 业务能力的复用与交互契约；
 * 真实三引擎回归由 V2 全量测试套件单独执行。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class MatchControllerTest {

    private lateinit var app: Application
    private var controller: MatchController? = null
    private var scope: CoroutineScope? = null
    private lateinit var engine: FakeEngine
    private lateinit var runner: FakeRunner

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE).edit().clear().commit()
        ProStore.clearAnalysisForBoardChange()
        ProStore.liveReview = null
        ProStore.liveReviewLabel = ""
        engine = FakeEngine()
        runner = FakeRunner()
        MatchController.resetFactoriesForTest()
        MatchController.engineFactory = { engine }
        MatchController.proRunnerFactory = { runner }
        EngineAssets.testReadyOverride = true
    }

    @After
    fun tearDown() {
        controller?.dispose()
        scope?.cancel()
        MatchController.resetFactoriesForTest()
        EngineAssets.testReadyOverride = null
    }

    private fun newController(): MatchController {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        return MatchController(app, s).also { controller = it }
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

    private class FakeEngine : GomokuEngine {
        val requests = ArrayList<AnalysisRequest>()
        var handler: suspend (AnalysisRequest, (Int, Int) -> Unit) -> Recommendation = { _, _ ->
            throw IllegalStateException("FakeEngine handler not configured")
        }

        override suspend fun analyze(
            request: AnalysisRequest,
            onProgress: (completed: Int, total: Int) -> Unit,
        ): Recommendation {
            synchronized(requests) { requests.add(request) }
            return handler(request, onProgress)
        }
    }

    private class FakeRunner : ProAnalysisRunner {
        data class Call(val state: GameState, val tier: AnalysisTier)

        val calls = ArrayList<Call>()
        var handler: suspend (GameState, AnalysisTier, (ProProgress) -> Unit, (ProAnalysisResult) -> Unit) -> ProAnalysisResult = { _, _, _, _ ->
            throw IllegalStateException("FakeRunner handler not configured")
        }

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

    private fun recommendation(
        x: Int,
        y: Int,
        color: Int,
        strength: Strength = Strength.STRONGEST,
        elapsedMs: Long = 120L,
    ) = Recommendation(
        x = x,
        y = y,
        color = color,
        strength = strength,
        elapsedMs = elapsedMs,
        evalText = "+120",
        windowCount = 1,
        tiled = false,
        evalScore = 120.0,
        depth = 12,
        nodes = 2048L,
    )

    private fun proResult(
        state: GameState,
        tier: AnalysisTier,
        bestX: Int,
        bestY: Int,
        partial: Boolean,
        elapsedMs: Long = 321L,
        cancelled: Boolean = false,
    ): ProAnalysisResult {
        val color = state.toMove
        val c1 = CandidateInfo(
            bestX, bestY, 1, color, listOf("Rapfi 主力引擎"),
            evalText = "+240", score = 240.0, depth = 14, nodes = 4096L, explanation = "首选说明",
        )
        val c2 = CandidateInfo(bestX + 1, bestY, 2, color, listOf("PentaZen 独立验证"), explanation = "备选二")
        val c3 = CandidateInfo(bestX, bestY + 1, 3, color, listOf("blupig 补充分析"), explanation = "备选三")
        val cands = if (partial) listOf(c1) else listOf(c1, c2, c3)
        return ProAnalysisResult(
            id = 7L,
            cols = state.cols,
            rows = state.rows,
            analyzingColor = color,
            tier = tier,
            createdAt = 1000L,
            candidates = cands,
            engineOpinions = emptyList(),
            divergence = false,
            divergenceNote = "",
            verificationNotes = listOf("测试固定数据"),
            threats = ThreatDetector.analyze(state.cols, state.rows, state.stones(), color),
            advantageColor = color,
            advantageText = "测试优势方向",
            evalText = "+240",
            winRate = WinRateEstimate(
                blackLow = 40, blackHigh = 50, whiteLow = 50, whiteHigh = 60,
                leader = color, confidence = "测试", calibrated = false, basis = "测试估算",
            ),
            llmOpinions = emptyList(),
            stageNotes = listOf("引擎阶段完成"),
            elapsedMsTotal = elapsedMs,
            resourceNote = "测试",
            partial = partial,
            cancelled = cancelled,
        )
    }

    @Test
    fun aiBlackOpensAutomaticallyAndUserOnlyEntersOpponentWhiteWithProgress() {
        val c = newController()
        assertTrue("冷启动未选边应请求执棋方弹层", c.consumeInitialSidePrompt())
        assertFalse("弹层提示只能消费一次", c.consumeInitialSidePrompt())
        assertEquals(15, c.ui.cols)
        assertEquals(15, c.ui.rows)

        val gate1 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate1.await()
            recommendation(7, 7, GameState.BLACK)
        }
        c.selectSide(GameState.BLACK)
        assertEquals(GameState.BLACK, c.ui.myColor)
        assertTrue(c.ui.summaryLine.contains("AI 执黑"))
        assertTrue("AI 执黑选边后应立刻开始首手计算", c.ui.autoBusy)
        assertTrue("选边会开新局并清空旧手数", c.ui.stoneCount == 0)
        waitFor("AI 首手请求应发给引擎") { engine.requests.size == 1 }
        val openingReq = engine.requests[0]
        assertEquals(0, openingReq.stones.size)
        assertEquals(GameState.BLACK, openingReq.analyzingColor)
        assertEquals(Strength.NORMAL, openingReq.strength)
        // 全自动应手已统一读取唯一五档设置（默认 STANDARD），不再读取独立 state.strength。
        assertEquals(AnalysisTier.STANDARD.rapfiPrimaryMs, openingReq.timeBudgetMs)
        assertEquals(AnalysisTier.STANDARD.maxDepth, openingReq.maxDepthOverride)

        gate1.complete(Unit)
        waitFor("AI 首手应落下") { c.ui.stoneCount == 1 && !c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 7))
        assertEquals(7, c.ui.recommendation?.x)
        assertEquals(7, c.ui.recommendation?.y)
        assertTrue(c.ui.resultText.contains("推荐：黑棋 H8"))
        assertTrue(c.ui.resultText.contains("已自动落下第一手"))
        assertTrue(c.ui.resultText.contains("对方白棋"))

        // 用户只录入对手（白棋）落点，不需要任何换色操作
        val gate2 = CompletableDeferred<Unit>()
        engine.handler = { _, progress ->
            progress(2, 5)
            gate2.await()
            recommendation(9, 9, GameState.BLACK)
        }
        c.onBoardTapped(8, 8)
        waitFor("白棋落子后 AI 应开始应手") { engine.requests.size == 2 && c.ui.autoBusy }
        assertEquals(GameState.WHITE, c.gameState.stoneAt(8, 8))
        assertEquals(2, c.ui.stoneCount)
        assertEquals(GameState.BLACK, c.ui.myColor)
        val secondReq = engine.requests[1]
        assertEquals(GameState.BLACK, secondReq.analyzingColor)
        assertEquals(2, secondReq.stones.size)
        assertTrue(secondReq.stones[1].color == GameState.WHITE)
        waitFor("真实进度回调应显示分段进度") { c.ui.resultText.contains("2 / 5 个局部棋盘") }
        assertEquals("Rapfi 分段分析中：2 / 5 个局部棋盘…", c.ui.autoProgressText)

        // 思考中重复点击棋盘应被拒绝且不产生额外棋子
        c.onBoardTapped(8, 8)
        assertEquals(2, c.ui.stoneCount)
        assertTrue(c.ui.noticeText?.contains("AI 正在计算") == true)

        gate2.complete(Unit)
        waitFor("AI 应手应落下黑棋") { c.ui.stoneCount == 3 && !c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(9, 9))
        assertEquals(3, c.ui.stoneCount)
        assertTrue(c.ui.resultText.contains("推荐：黑棋 J10"))
        assertTrue(c.ui.resultText.contains("请录入对方（白棋）"))
        assertEquals(GameState.BLACK, c.ui.myColor)
    }

    @Test
    fun aiWhiteWaitsForOpponentBlackAndAutoHandlesColorsAndTurns() {
        val c = newController()
        c.consumeInitialSidePrompt()
        c.selectSide(GameState.WHITE)
        assertEquals(GameState.WHITE, c.ui.myColor)
        assertTrue(c.ui.summaryLine.contains("AI 执白"))
        assertFalse("AI 执白开局等待对手黑棋，不应空算", c.ui.autoBusy)
        assertEquals(0, engine.requests.size)
        assertTrue(c.ui.resultText.contains("请录入对方（黑棋）的第一手"))

        val gate1 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate1.await()
            recommendation(8, 8, GameState.WHITE)
        }
        c.onBoardTapped(7, 7)
        waitFor("录入对手黑棋后 AI 应计算白棋") { engine.requests.size == 1 && c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 7))
        assertEquals(1, c.ui.stoneCount)
        assertEquals(GameState.WHITE, engine.requests[0].analyzingColor)
        gate1.complete(Unit)
        waitFor("AI 白棋应落下") { c.ui.stoneCount == 2 && !c.ui.autoBusy }
        assertEquals(GameState.WHITE, c.gameState.stoneAt(8, 8))

        val gate2 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate2.await()
            recommendation(10, 10, GameState.WHITE)
        }
        c.onBoardTapped(9, 9)
        waitFor("再次录入对手黑棋后 AI 应计算") { engine.requests.size == 2 && c.ui.autoBusy }
        assertEquals("用户仍只录入黑棋", GameState.BLACK, c.gameState.stoneAt(9, 9))
        assertEquals(GameState.WHITE, engine.requests[1].analyzingColor)
        gate2.complete(Unit)
        waitFor("AI 第二手白棋应落下") { c.ui.stoneCount == 4 && !c.ui.autoBusy }
        assertEquals(GameState.WHITE, c.gameState.stoneAt(10, 10))

        // 悔棋撤回最近一轮（白 AI + 黑对手），回到等待对手录入，不额外切换颜色
        c.undoLastRound()
        assertEquals("最后一轮双方棋子均被撤回", 2, c.ui.stoneCount)
        assertEquals(2, engine.requests.size)
        assertFalse(c.ui.autoBusy)
        assertTrue(c.ui.noticeText?.contains("已悔棋") == true)
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 7))
        assertEquals(GameState.WHITE, c.gameState.stoneAt(8, 8))
        assertTrue(c.ui.resultText.contains("请录入对方（黑棋）"))

        val gate3 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate3.await()
            recommendation(11, 11, GameState.WHITE)
        }
        c.onBoardTapped(9, 9)
        waitFor("重新录入黑棋后应重新计算 AI 应手") { engine.requests.size == 3 && c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(9, 9))
        gate3.complete(Unit)
        waitFor("重算后的白棋应落下") { c.ui.stoneCount == 4 && !c.ui.autoBusy }
        assertEquals(GameState.WHITE, c.gameState.stoneAt(11, 11))
        assertEquals(4, c.ui.stoneCount)
    }

    @Test
    fun undoOnlyAiOpeningRecalculatesFirstMove() {
        val c = newController()
        c.consumeInitialSidePrompt()
        val gate1 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate1.await()
            recommendation(7, 7, GameState.BLACK)
        }
        c.selectSide(GameState.BLACK)
        waitFor("首手请求") { engine.requests.size == 1 }
        gate1.complete(Unit)
        waitFor("首手应落下") { c.ui.stoneCount == 1 && !c.ui.autoBusy }

        val gate2 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate2.await()
            recommendation(6, 6, GameState.BLACK)
        }
        c.undoLastRound()
        waitFor("撤回 AI 开局第一手后应重新计算") { engine.requests.size == 2 && c.ui.autoBusy }
        assertEquals(0, c.ui.stoneCount)
        assertTrue(c.ui.noticeText?.contains("已悔棋") == true)
        gate2.complete(Unit)
        waitFor("重算后的首手应落在 6,6") { c.ui.stoneCount == 1 && !c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(6, 6))
        assertEquals(GameState.EMPTY, c.gameState.stoneAt(7, 7))
    }

    @Test
    fun engineFailureShowsErrorAndBoardTapRetriesWithoutPlacingWrongStone() {
        val c = newController()
        c.consumeInitialSidePrompt()
        var fail = true
        engine.handler = { _, _ ->
            if (fail) throw EngineException("boom") else recommendation(6, 6, GameState.BLACK)
        }
        c.selectSide(GameState.BLACK)
        waitFor("引擎失败应结束忙碌态") { !c.ui.autoBusy && engine.requests.size == 1 }
        assertTrue(c.ui.resultText.contains("分析失败：boom"))
        assertEquals(MessageTone.DANGER, c.ui.tone)
        assertNull(c.ui.recommendation)
        assertEquals(0, c.ui.stoneCount)

        fail = false
        // 当前轮到 AI：点棋盘是重试 AI，绝不能误录成白棋
        c.onBoardTapped(0, 0)
        waitFor("重试后 AI 应落下黑棋") { engine.requests.size == 2 && c.ui.stoneCount == 1 && !c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(6, 6))
        assertEquals(GameState.EMPTY, c.gameState.stoneAt(0, 0))
        assertTrue("重试请求仍为空盘 request", engine.requests[1].stones.isEmpty())
    }

    @Test
    fun missingEngineAssetsBlocksAutoAndProWithoutFakeResultsThenRetryWorks() {
        EngineAssets.testReadyOverride = false
        val c = newController()
        c.consumeInitialSidePrompt()
        c.selectSide(GameState.BLACK)
        assertFalse(c.ui.autoBusy)
        assertEquals(0, engine.requests.size)
        assertTrue(c.ui.resultText.contains("需要先准备 Rapfi 离线引擎资源"))
        assertEquals(MessageTone.WARNING, c.ui.tone)

        EngineAssets.testReadyOverride = true
        engine.handler = { _, _ -> recommendation(7, 7, GameState.BLACK) }
        c.onBoardTapped(0, 0)
        waitFor("准备引擎后点击棋盘重试 AI") { c.ui.stoneCount == 1 && !c.ui.autoBusy }
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 7))

        // 专业模式缺引擎时不能产生任何伪造结果
        val c2 = newController()
        c2.switchToProMode()
        EngineAssets.testReadyOverride = false
        c2.startProAnalysis()
        assertFalse(c2.ui.proBusy)
        assertEquals(0, runner.calls.size)
        assertTrue(c2.ui.resultText.contains("需要先准备 Rapfi 离线引擎资源"))
        assertNull(c2.ui.recommendation)
        assertNull(ProStore.result)
    }

    @Test
    fun manualBlackOpeningSurvivesReentryAndAlternatesWithoutForcedFirstMove() {
        val first = newController()
        first.consumeInitialSidePrompt()
        first.selectSide(GameState.BLACK, manualOpening = true)
        assertTrue(first.ui.manualBlackOpening)
        assertEquals(0, first.ui.stoneCount)
        assertTrue("手动首手模式不得自动请求引擎", engine.requests.isEmpty())
        first.dispose()
        scope?.cancel()

        // 重建控制器后仍等待用户选点，不能因状态恢复而变成自动抢首手。
        val c = newController()
        c.reloadFromPrefs()
        assertTrue(c.ui.manualBlackOpening)
        assertEquals(0, c.ui.stoneCount)
        assertTrue(engine.requests.isEmpty())
        c.setTier(AnalysisTier.HIGH)
        assertTrue("档位变化也不得抢走手动首手", c.ui.manualBlackOpening && engine.requests.isEmpty())
        c.onBoardTapped(3, 4)
        assertEquals(GameState.BLACK, c.gameState.stoneAt(3, 4))
        assertEquals(1, c.ui.stoneCount)
        assertFalse(c.ui.manualBlackOpening)
        assertTrue("指定黑棋首手后应等待录入白棋，而不是立刻请求 AI 黑棋", engine.requests.isEmpty())

        engine.handler = { _, _ -> recommendation(7, 7, GameState.BLACK) }
        c.onBoardTapped(5, 6)
        waitFor("录入白棋后 AI 应自动下黑棋") { c.ui.stoneCount == 3 && !c.ui.autoBusy }
        assertEquals(GameState.WHITE, c.gameState.stoneAt(5, 6))
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 7))
        val request = engine.requests.single()
        assertEquals(GameState.BLACK, request.analyzingColor)
        assertEquals(listOf(GameState.BLACK, GameState.WHITE), request.stones.map { it.color })
    }

    @Test
    fun boardSizeValidationRectangularSwitchAndPersistence() {
        val c = newController()
        c.consumeInitialSidePrompt()
        assertFalse(c.applyBoardSize(4, 10))
        assertFalse(c.applyBoardSize(15, 41))
        assertTrue(c.ui.noticeText?.contains("5–40") == true)
        assertEquals(15, c.ui.cols)

        assertTrue(c.applyBoardSize(12, 18))
        assertEquals(12, c.ui.cols)
        assertEquals(18, c.ui.rows)
        assertTrue(c.ui.noticeText?.contains("12 列 × 18 行") == true)
        val saved = app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).getString("game_state", "")
        assertTrue(saved!!.startsWith("12,18,"))

        assertTrue(c.applyBoardSize(5, 40))
        assertEquals(5, c.ui.cols)
        assertEquals(40, c.ui.rows)
        assertTrue(c.applyBoardSize(40, 5))
        assertEquals(40, c.ui.cols)
        assertEquals(5, c.ui.rows)

        // 尺寸变化清空棋局、重置视口并递增复位序号
        c.consumeInitialSidePrompt()
        val gate = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate.await()
            recommendation(7, 2, GameState.BLACK)
        }
        c.selectSide(GameState.BLACK)
        waitFor("AI 首手请求") { engine.requests.size == 1 }
        gate.complete(Unit)
        waitFor("AI 首手落下") { c.ui.stoneCount == 1 && !c.ui.autoBusy }
        c.savedViewport = BoardViewport(2f, 12f, -8f, c.ui.cols, c.ui.rows)
        val resetBefore = c.ui.viewportResetSeq
        // 尺寸切换会自动发起 AI 执黑的新首手；独立闸门避免已完成的上一个 gate 让新首手抢先落子。
        val resizeGate = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            resizeGate.await()
            recommendation(7, 2, GameState.BLACK)
        }
        assertTrue(c.applyBoardSize(15, 15))
        assertEquals(0, c.ui.stoneCount)
        assertNull("尺寸变化后旧缩放失效", c.savedViewport)
        assertEquals(resetBefore + 1, c.ui.viewportResetSeq)
        assertEquals(15, c.ui.cols)
        assertEquals(15, c.ui.rows)
        resizeGate.complete(Unit)
        // myColor 仍为黑，棋盘清空后回合归黑方（AI），自动重新开始
        waitFor("尺寸变化后 AI 执黑应自动重新开局") { engine.requests.size == 2 && c.ui.stoneCount == 1 && !c.ui.autoBusy }
        assertTrue(engine.requests[1].stones.isEmpty())
        assertEquals(GameState.BLACK, engine.requests[1].analyzingColor)
        assertEquals(15, engine.requests[1].cols)
        assertEquals(15, engine.requests[1].rows)
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 2))
    }

    @Test
    fun controllerRestoresSavedGameAndReloadsExternalV2Changes() {
        val c1 = newController()
        c1.consumeInitialSidePrompt()
        val gate1 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate1.await()
            recommendation(8, 8, GameState.WHITE)
        }
        c1.selectSide(GameState.WHITE)
        c1.onBoardTapped(7, 7)
        waitFor("首手录入后应开始 AI") { engine.requests.size == 1 && c1.ui.autoBusy }
        c1.onHostPause()
        c1.dispose()

        val gate2 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate2.await()
            recommendation(8, 8, GameState.WHITE)
        }
        val c2 = newController()
        assertEquals("棋盘尺寸从共享偏好恢复", 15, c2.ui.cols)
        assertEquals("已保存棋局应完整恢复", 1, c2.ui.stoneCount)
        assertEquals(GameState.WHITE, c2.ui.myColor)
        assertEquals(GameState.BLACK, c2.gameState.stoneAt(7, 7))
        // 轮到 AI 白棋，恢复后应自动续算
        waitFor("恢复后 AI 白棋应自动续算") { engine.requests.size == 2 && c2.ui.autoBusy }
        gate2.complete(Unit)
        waitFor("续算白棋应落下") { c2.ui.stoneCount == 2 && !c2.ui.autoBusy }
        assertEquals(GameState.WHITE, c2.gameState.stoneAt(8, 8))

        // 模拟 V2 完整页面期间外部修改共享偏好
        val external = GameState(12, 18)
        external.place(2, 2, GameState.BLACK)
        external.place(3, 3, GameState.WHITE)
        external.place(4, 4, GameState.BLACK)
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit()
            .putString("game_state", external.serialize())
            .putInt("my_color", GameState.BLACK)
            .commit()
        val resetBefore = c2.ui.viewportResetSeq
        c2.savedViewport = BoardViewport(2f, 5f, 5f, 15, 15)
        val gate3 = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate3.await()
            recommendation(5, 5, GameState.BLACK)
        }
        c2.reloadFromPrefs()
        assertEquals(12, c2.ui.cols)
        assertEquals(18, c2.ui.rows)
        assertEquals(3, c2.ui.stoneCount)
        assertEquals(GameState.BLACK, c2.ui.myColor)
        assertNull(c2.savedViewport)
        assertEquals(resetBefore + 1, c2.ui.viewportResetSeq)
        // 最后一手为 AI 黑？外部序列最后一手是黑棋，按轮次推导轮到白（对手），此时应等待录入
        waitFor("外部局面载入后 AI 请求数不变，等待对手白棋") { !c2.ui.autoBusy }
        assertEquals(3, c2.ui.stoneCount)
        assertTrue(c2.ui.resultText.contains("请录入对方（白棋）"))
    }

    @Test
    fun proModeManualBlackWhiteEntryLongPressUndoClearAndWinDetection() {
        val c = newController()
        c.consumeInitialSidePrompt()
        c.switchToProMode()
        assertTrue(c.ui.proMode)
        assertEquals(GameState.BLACK, c.ui.proAnalyzeColor)
        assertEquals(GameState.BLACK, c.ui.proEntryColor)

        c.onBoardTapped(7, 7)
        assertEquals(GameState.BLACK, c.gameState.stoneAt(7, 7))
        assertEquals("录入一色后自动切换到另一色", GameState.WHITE, c.ui.proEntryColor)
        c.onBoardTapped(7, 7)
        assertEquals(1, c.ui.stoneCount)
        assertTrue(c.ui.noticeText?.contains("已有黑棋") == true)
        c.onBoardTapped(8, 8)
        assertEquals(GameState.WHITE, c.gameState.stoneAt(8, 8))

        // 长按修改/移除棋子
        c.onStoneLongPress(7, 7)
        assertEquals(GameState.EMPTY, c.gameState.stoneAt(7, 7))
        assertEquals(1, c.ui.stoneCount)
        assertEquals(GameState.BLACK, c.ui.proEntryColor)
        assertTrue(c.ui.noticeText?.contains("已移除 H8 的黑棋") == true)

        // 悔棋一手
        c.undoLastRound()
        assertEquals(0, c.ui.stoneCount)

        // 切换分析方/录入颜色/档位
        c.setAnalyzeColor(GameState.WHITE)
        assertEquals(GameState.WHITE, c.ui.proAnalyzeColor)
        assertEquals(GameState.BLACK, c.ui.proEntryColor)
        c.setTier(AnalysisTier.HIGH)
        assertEquals("高", c.ui.proTier.label)
        assertTrue(c.ui.resultText.contains("高"))

        // 黑棋五连：真实规则判定并生成胜利连线
        c.setAnalyzeColor(GameState.BLACK)
        c.setEntryColor(GameState.BLACK)
        for (x in 0..4) {
            c.setEntryColor(GameState.BLACK)
            c.onBoardTapped(x, 0)
        }
        assertEquals(5, c.ui.stoneCount)
        assertNotNull("应检测到五连", c.ui.winLine)
        assertEquals(5, c.ui.winLine!!.size)
        assertTrue(c.ui.resultText.contains("已五连"))
        assertEquals(MessageTone.ACCENT, c.ui.tone)

        c.confirmClearProBoard()
        assertEquals(0, c.ui.stoneCount)
        assertNull(c.ui.winLine)
        assertTrue(c.ui.resultText.contains("棋盘已清空"))
    }

    @Test
    fun proAnalysisShowsRealProgressPartialFinalCandidatesAndStopKeepsPartial() {
        val c = newController()
        c.consumeInitialSidePrompt()
        c.switchToProMode()
        c.setAnalyzeColor(GameState.BLACK)
        c.setEntryColor(GameState.BLACK)
        c.onBoardTapped(7, 7)
        c.setEntryColor(GameState.WHITE)
        c.onBoardTapped(8, 8)
        c.setEntryColor(GameState.BLACK)
        c.onBoardTapped(9, 9)
        assertEquals(3, c.ui.stoneCount)
        c.setTier(AnalysisTier.HIGH)
        assertEquals("高", c.ui.proTier.label)

        val partialGate = CompletableDeferred<Unit>()
        val finalGate = CompletableDeferred<Unit>()
        runner.handler = { state, tier, onProgress, onPartial ->
            onProgress(ProProgress("引擎分析", "Rapfi 主力搜索中", 2, 6))
            onPartial(proResult(state, tier, 10, 11, partial = true, elapsedMs = 120L))
            partialGate.complete(Unit)
            finalGate.await()
            proResult(state, tier, 12, 13, partial = false, elapsedMs = 321L)
        }
        c.startProAnalysis()
        assertTrue(c.ui.proBusy)
        waitFor("部分结果与进度应回传 UI") {
            partialGate.isCompleted && c.ui.recommendation?.x == 10 && c.ui.proStep == 2 && c.ui.proTotalSteps == 6
        }
        assertEquals(1, runner.calls.size)
        val call = runner.calls[0]
        assertEquals(3, call.state.history.size)
        assertEquals(GameState.BLACK, call.state.toMove)
        assertEquals(AnalysisTier.HIGH, call.tier)
        assertEquals("引擎分析", c.ui.proProgressStage)
        assertEquals("Rapfi 主力搜索中", c.ui.proProgressDetail)
        assertEquals(2, c.ui.proStep)
        assertEquals(6, c.ui.proTotalSteps)
        assertEquals(10, c.ui.recommendation?.x)
        assertEquals(11, c.ui.recommendation?.y)
        assertEquals("+240", c.ui.recommendation?.evalText)
        assertEquals(1, c.ui.candidates.size)
        assertEquals(true, c.ui.proResult?.partial)
        assertEquals(true, ProStore.result?.partial)
        assertTrue(c.ui.resultText.contains("分析中（部分结果已更新）"))
        assertEquals(MessageTone.NEUTRAL, c.ui.tone)

        finalGate.complete(Unit)
        waitFor("最终结果应完成并退出忙碌态") { !c.ui.proBusy && c.ui.recommendation?.x == 12 }
        assertEquals(13, c.ui.recommendation?.y)
        assertEquals("+240", c.ui.recommendation?.evalText)
        assertEquals(3, c.ui.candidates.size)
        assertEquals(listOf(1, 2, 3), c.ui.candidates.map { it.rank }.sorted())
        assertEquals(false, c.ui.proResult?.partial)
        assertEquals(false, ProStore.result?.partial)
        assertTrue(c.ui.resultText.contains("分析完成"))
        assertTrue(c.ui.resultText.contains("首选 M14"))
        assertTrue(c.ui.resultText.contains("321ms"))
        assertTrue(c.ui.resultText.contains("高"))
        assertTrue(c.ui.resultText.contains("测试优势方向"))
        assertEquals("高 · 321ms", c.ui.recommendationMeta)
        assertEquals(MessageTone.ACCENT, c.ui.tone)
        assertEquals(0, c.ui.proStep)
        assertEquals(0, c.ui.proTotalSteps)
    }

    @Test
    fun proAnalysisCancellationKeepsLatestPartialWithoutFakingFinal() {
        val c = newController()
        c.consumeInitialSidePrompt()
        c.switchToProMode()
        c.setAnalyzeColor(GameState.BLACK)
        c.setEntryColor(GameState.BLACK)
        c.onBoardTapped(7, 7)
        c.setEntryColor(GameState.WHITE)
        c.onBoardTapped(8, 8)

        val gate = CompletableDeferred<Unit>()
        runner.handler = { state, tier, onProgress, onPartial ->
            onProgress(ProProgress("引擎分析", "Rapfi 主力搜索中", 1, 4))
            onPartial(proResult(state, tier, 9, 9, partial = true, elapsedMs = 95L))
            try {
                gate.await()
            } catch (e: CancellationException) {
                throw e
            }
            proResult(state, tier, 10, 10, partial = false)
        }
        c.startProAnalysis()
        waitFor("部分结果应先显示") { c.ui.recommendation?.x == 9 && ProStore.result?.partial == true }
        assertTrue(c.ui.proBusy)

        c.stopProAnalysis()
        waitFor("停止后应退出分析忙碌态并保留部分结果") { !c.ui.proBusy && ProStore.result?.cancelled == true }
        val stopped = ProStore.result!!
        assertTrue(stopped.partial)
        assertTrue(stopped.cancelled)
        assertEquals(9, c.ui.recommendation?.x)
        assertEquals(1, c.ui.candidates.size)
        assertTrue(c.ui.resultText.contains("已停止分析，保留已完成的部分结果"))
        assertEquals(MessageTone.WARNING, c.ui.tone)
        assertFalse(c.ui.proBusy)
        assertEquals(1, runner.calls.size)
    }

    @Test
    fun unifiedTierAloneDrivesAutoAiBudgetAndRecomputesOnChange() {
        ProSettings(app).tier = AnalysisTier.ULTRA_MAX
        val c = newController()
        c.consumeInitialSidePrompt()
        val gate = CompletableDeferred<Unit>()
        engine.handler = { _, _ ->
            gate.await()
            recommendation(7, 7, GameState.BLACK)
        }
        c.selectSide(GameState.BLACK)
        waitFor("选择执棋方后应发出自动应手请求") { engine.requests.size == 1 }
        val maxReq = engine.requests[0]
        assertEquals(AnalysisTier.ULTRA_MAX.rapfiPrimaryMs, maxReq.timeBudgetMs)
        assertEquals(AnalysisTier.ULTRA_MAX.maxDepth, maxReq.maxDepthOverride)
        assertEquals(Strength.STRONGEST, maxReq.strength)
        assertEquals("Ultra Max", c.ui.recommendationMeta)
        assertEquals("Ultra Max", ProSettings(app).tier.label)

        // 修改唯一档位会取消旧计算并用新预算重新请求，不需要再调用旧的 setStrength。
        c.setTier(AnalysisTier.INSTANT)
        waitFor("修改档位后应重新发起自动应手计算") { engine.requests.size == 2 }
        val instantReq = engine.requests[1]
        assertEquals(AnalysisTier.INSTANT.rapfiPrimaryMs, instantReq.timeBudgetMs)
        assertEquals(AnalysisTier.INSTANT.maxDepth, instantReq.maxDepthOverride)
        assertEquals(Strength.EASY, instantReq.strength)
        assertEquals("低", c.ui.recommendationMeta)
        assertEquals(AnalysisTier.INSTANT, ProSettings(app).tier)
        assertTrue(c.ui.autoBusy)
        gate.cancel()
    }
}