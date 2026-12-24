package com.papergomoku

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.ProProgress
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.CoachReport
import com.papergomoku.model.EngineOpinion
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.WinRateEstimate
import com.papergomoku.service.CoachService
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.ui.AnalysisActivity
import com.papergomoku.ui.CoachActivity
import com.papergomoku.ui.ReviewActivity
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.analysis.AnalysisRunner
import com.papergomoku.v3.analysis.AnalysisController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M3 分析页 UI 交互测试（Robolectric SDK 35 NATIVE，非真机）：
 * 使用可注入 Fake Runner 与 V2 真实 ReviewService + 确定性 FakeEngine，验证真实 UI 交互
 * 与数据展示契约；真实引擎/模型输出由 V3AnalysisRealIntegrationTest 覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3AnalysisUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private lateinit var runner: UiFakeRunner

    @Before
    fun setUp() {
        val app: Context = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
        ProStore.updateBoard(GameState(15, 15))
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        runner = UiFakeRunner()
        EngineAssets.testReadyOverride = true
        AnalysisController.resetFactoriesForTest()
        AnalysisController.runnerFactory = { runner }
        AnalysisController.reviewFactory = { ctx, ready ->
            ReviewService(
                evaluator = MoveEvaluator(UiConstantEngine(), ready),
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
        AnalysisController.resetFactoriesForTest()
        EngineAssets.testReadyOverride = null
    }

    private fun waitText(text: String, timeoutMs: Long = 6_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(10)
        }
        throw AssertionError("等待文本超时：$text")
    }

    private fun dismissInitialSideSheetIfOpen() {
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    private fun openAnalysis() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
    }

    private fun seedThreeStonesViaController() {
        val c = compose.activity.analysisControllerForTest
        compose.runOnUiThread {
            c.toggleEditing()
            c.setEditColor(GameState.BLACK)
            c.onBoardTapped(7, 7)
            c.setEditColor(GameState.WHITE)
            c.onBoardTapped(8, 8)
            c.setEditColor(GameState.BLACK)
            c.onBoardTapped(7, 8)
            c.toggleEditing()
        }
        compose.waitForIdle()
    }

    private fun sampleResult(state: GameState, tier: AnalysisTier, divergence: Boolean = true): ProAnalysisResult {
        val color = state.toMove
        return ProAnalysisResult(
            id = System.nanoTime(),
            cols = state.cols,
            rows = state.rows,
            analyzingColor = color,
            tier = tier,
            createdAt = System.currentTimeMillis(),
            candidates = listOf(
                CandidateInfo(7, 7, 1, color, listOf("Rapfi 0.44.01"), "+142", 142.0, 13, 18_000, "控制中心并兼顾横向连接。"),
                CandidateInfo(8, 7, 2, color, listOf("Rapfi 0.44.01", "PentaZen15"), "+95", 95.0, 9, 9_000, "扩展右侧空间。"),
                CandidateInfo(6, 7, 3, color, listOf("Rapfi 0.44.01"), "+70", 70.0, 8, 8_000, "稳健防守。"),
            ),
            engineOpinions = listOf(
                EngineOpinion("rapfi", "Rapfi", "0.44.01", "主力引擎", true, true, 7, 7, 142.0, "+142", 13, 18_000, 1_400, 320, "真实输出"),
                EngineOpinion("pentazen", "PentaZen15", "1.0", "第二验证引擎", true, true, 8, 7, 95.0, "+095", 9, 9_000, 1_000, 280, "独立搜索"),
                EngineOpinion("blupig", "Blupig", "1.0", "补充验证引擎", true, false, note = "当前档位不启用补充引擎"),
            ),
            divergence = divergence,
            divergenceNote = if (divergence) "Rapfi 首选 H8，PentaZen15 首选 I8：中心控制与右侧扩展存在分歧" else "参与引擎首选一致：H8",
            verificationNotes = listOf("验证引擎独立搜索完成"),
            threats = ThreatDetector.analyze(state.cols, state.rows, state.stones(), color),
            advantageColor = color,
            advantageText = "${GameState.colorName(color)}略优，中心控制更强。",
            evalText = "+142",
            winRate = WinRateEstimate(55, 79, 21, 45, null, "低（未校准）", false, "仅由 Rapfi 评分与棋型边界估算，未完成自对弈校准"),
            llmOpinions = listOf(
                LlmOpinion("主力解释", "qwen", "Qwen2.5-1.5B Instruct", true, "【局势】引擎首选 H8。\n\n【关键点】注意 I8 附近的防守。", 4200, 8.4, emptyList()),
                LlmOpinion("独立审查", "deepseek", "DeepSeek-R1-Distill-Qwen-1.5B", false, error = "未参与：当前档位不调用该语言模型"),
                LlmOpinion("补充分析", "minicpm", "MiniCPM4-0.5B", false, error = "未参与：当前档位不调用该语言模型"),
            ),
            stageNotes = listOf("主力搜索完成", "验证引擎完成"),
            elapsedMsTotal = 654,
            resourceNote = "资源状态正常（测试数据）",
            partial = false,
            cancelled = false,
        )
    }

    private inner class UiFakeRunner : AnalysisRunner {
        val calls = ArrayList<Pair<GameState, AnalysisTier>>()
        var divergence = true
        override suspend fun analyze(
            state: GameState,
            tier: AnalysisTier,
            onProgress: (ProProgress) -> Unit,
            onPartial: (ProAnalysisResult) -> Unit,
        ): ProAnalysisResult {
            calls.add(state.copyState() to tier)
            onProgress(ProProgress("主引擎搜索", "Rapfi 正在搜索 ${state.cols}×${state.rows}", 2, 5))
            Thread.sleep(20)
            return sampleResult(state, tier, divergence)
        }
    }

    private class UiConstantEngine : com.papergomoku.engine.GomokuEngine {
        override suspend fun analyze(
            request: com.papergomoku.engine.AnalysisRequest,
            onProgress: (Int, Int) -> Unit,
        ) = com.papergomoku.engine.Recommendation(
            x = 7, y = 7, color = request.analyzingColor,
            strength = com.papergomoku.model.Strength.EASY,
            elapsedMs = 12, evalText = "+142", windowCount = 1, tiled = false,
        )
    }

    @Test
    fun positionAnalysisShowsRealResultAndEngineDivergenceAndLLMStates() {
        openAnalysis()
        seedThreeStonesViaController()
        waitText("开始分析")
        compose.onNodeWithText("开始分析").performSemanticsAction(SemanticsActions.OnClick)
        waitText("分析完成")

        assertTrue("应展示真实候选坐标", compose.onAllNodesWithText("H8").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("多引擎意见").fetchSemanticsNodes().isNotEmpty())
        assertTrue("多引擎分歧必须显示", compose.onAllNodesWithText("引擎存在分歧").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("Rapfi", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("PentaZen15", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("未参与引擎必须标注未参与", compose.onAllNodesWithText("未参与", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("胜率必须标注未校准估算", compose.onAllNodesWithText("未校准估算", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("语言模型实际推理状态", compose.onAllNodesWithText("实际推理").fetchSemanticsNodes().isNotEmpty())
        assertTrue("未运行模型明确未参与", compose.onAllNodesWithText("未参与：当前档位不调用该语言模型").fetchSemanticsNodes().isNotEmpty())
        assertTrue("模型解释应与引擎分开展示", compose.onAllNodesWithText("本地模型解释").fetchSemanticsNodes().isNotEmpty())

        // 复杂引擎数据默认折叠，点击后展开真实细节
        compose.onNodeWithText("展开引擎技术细节").performSemanticsAction(SemanticsActions.OnClick)
        waitText("收起引擎技术细节")
        assertTrue(compose.onAllNodesWithText("复核记录", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("验证引擎独立搜索完成", substring = true).fetchSemanticsNodes().isNotEmpty())

        // 点击候选卡定位棋盘（状态提示真实坐标）
        compose.onAllNodesWithText("定位")[0].performSemanticsAction(SemanticsActions.OnClick)
        waitText("已定位到 H8")
    }

    @Test
    fun tierSheetAndSideToggleUpdateRealConfiguration() {
        openAnalysis()
        compose.onNodeWithContentDescription("选择分析档位").performSemanticsAction(SemanticsActions.OnClick)
        waitText("分析档位")
        waitText("当前思考档位：中 · Standard")
        compose.onNodeWithContentDescription("思考档位 高").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        waitText("档位 High")
        assertEquals(AnalysisTier.HIGH, compose.activity.analysisControllerForTest.ui.tier)

        compose.onNodeWithText("分析 黑棋").performSemanticsAction(SemanticsActions.OnClick)
        waitText("分析 白棋")
        assertEquals(GameState.WHITE, compose.activity.analysisControllerForTest.ui.analyzingColor)
    }

    @Test
    fun editModeUndoClearAndBoardStatePersistsAcrossTabSwitch() {
        openAnalysis()
        compose.onNodeWithText("摆棋").performSemanticsAction(SemanticsActions.OnClick)
        waitText("完成摆棋")
        val c = compose.activity.analysisControllerForTest
        compose.runOnUiThread {
            c.setEditColor(GameState.BLACK)
            c.onBoardTapped(7, 7)
            c.setEditColor(GameState.WHITE)
            c.onBoardTapped(8, 8)
        }
        compose.waitForIdle()
        assertEquals(2, c.ui.stoneCount)
        assertTrue(compose.onAllNodesWithText("第 2 手 · 15×15", substring = true).fetchSemanticsNodes().isNotEmpty())

        compose.onNodeWithText("悔棋").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(1, c.ui.stoneCount)

        // 切到模型页再回分析页：分析局面不能丢
        compose.onNodeWithText("模型").performClick()
        waitText("语言模型")
        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        assertEquals("页面切换后分析局面应保留", 1, c.ui.stoneCount)
        assertEquals(7, c.analysisPosition().history[0].x)

        compose.onNodeWithText("清空").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(0, c.ui.stoneCount)
        compose.onNodeWithText("完成摆棋").performSemanticsAction(SemanticsActions.OnClick)
        waitText("摆棋")
    }

    @Test
    fun reviewMoveSelectionAndCoachFlowWorkInUi() {
        openAnalysis()
        seedThreeStonesViaController()
        compose.onNodeWithText("开始分析").performSemanticsAction(SemanticsActions.OnClick)
        waitText("分析完成")

        compose.onNodeWithText("棋局复盘").performSemanticsAction(SemanticsActions.OnClick)
        waitText("开始逐步复盘")
        compose.onNodeWithText("开始逐步复盘").performSemanticsAction(SemanticsActions.OnClick)
        waitText("复盘完成：共 3 手")

        compose.onAllNodesWithText("第 2 手 · 白棋 I9")[0].performSemanticsAction(SemanticsActions.OnClick)
        waitText("正在查看第 2 手后的局面")
        val c = compose.activity.analysisControllerForTest
        assertEquals(2, c.boardState().history.size)
        assertTrue(compose.onAllNodesWithText("继续分析").fetchSemanticsNodes().isNotEmpty())

        compose.onAllNodesWithText("回到终局")[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(null, c.ui.selectedReviewIndex)

        // AI 教练 tab -> 生成确定性教练报告（无本地模型时明确标注）
        compose.onNodeWithText("AI 教练").performSemanticsAction(SemanticsActions.OnClick)
        waitText("生成教练讲解")
        compose.onNodeWithText("生成教练讲解").performSemanticsAction(SemanticsActions.OnClick)
        waitText("确定性规则化讲解")
        assertTrue(compose.onAllNodesWithText("为什么推荐", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("对手", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertNotNull(c.ui.coach)

        // 以历史局面继续分析：自动切回局面分析并真实调用 Runner，局面截断到第 2 手
        compose.onNodeWithText("棋局复盘").performSemanticsAction(SemanticsActions.OnClick)
        waitText("逐手评价")
        compose.onAllNodesWithText("第 2 手 · 白棋 I9")[0].performSemanticsAction(SemanticsActions.OnClick)
        waitText("正在查看第 2 手后的局面")
        compose.onNodeWithText("继续分析").performSemanticsAction(SemanticsActions.OnClick)
        waitText("分析完成")
        assertEquals(2, c.analysisPosition().history.size)
        assertEquals(2, runner.calls.last().first.history.size)
        assertEquals(GameState.BLACK, runner.calls.last().first.toMove)
    }

    @Test
    fun analysisMenuKeepsV2LegacyEntriesWithRealIntents() {
        openAnalysis()
        compose.onNodeWithContentDescription("分析页菜单").performClick()
        waitText("V2 战局分析")
        assertTrue(compose.onAllNodesWithText("V2 AI 教练").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("V2 整盘复盘").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("主界面专业模式（V2）").fetchSemanticsNodes().isNotEmpty())

        compose.onNodeWithText("V2 战局分析").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertNotNull(intent)
        assertEquals(AnalysisActivity::class.java.name, intent.component?.className)
        assertNotNull("打开 V2 前应把当前分析局面同步到 ProStore", ProStore.state())
    }
}