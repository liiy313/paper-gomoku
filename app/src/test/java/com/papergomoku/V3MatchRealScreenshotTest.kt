package com.papergomoku

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.match.ProAnalysisRunner
import com.papergomoku.v3.theme.PaperThemeMode
import com.papergomoku.v3.theme.PaperUiPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * M2 对局页真实引擎截图（Robolectric SDK 35 + NATIVE 绘制 + 宿主 x64 Rapfi 真实进程）。
 *
 * 来源声明：这些图片由 Robolectric 渲染 V3 Compose 界面得到，AI 落子与专业分析调用真实
 * Rapfi 二进制与真实 ProAnalysisOrchestrator，不使用固定假数据；但它们不是一加 15 真机截图，
 * 也不代表 ARM64 真机的性能数据。需要环境变量 RAPFI_TEST_BINARY 指向可执行宿主 x64 Rapfi，
 * 未提供时相关用例会被跳过而不是伪造截图。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3MatchRealScreenshotTest {

    private val envRule = RealEngineScreenshotEnvRule()
    private val compose = createAndroidComposeRule<ShellActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(envRule).around(compose)

    private val shotsDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots-m2-real").apply { mkdirs() }

    private fun controller(): MatchController = compose.activity.matchControllerForTest

    private fun waitText(text: String, timeoutMs: Long = 6_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitNoText(text: String, timeoutMs: Long = 6_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitReal(message: String, timeoutMs: Long = 25_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) {
                compose.waitForIdle()
                return
            }
            Thread.sleep(25L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertTrue(message, condition())
    }

    private fun scrollMatchToBottom() {
        repeat(2) {
            compose.onRoot().performTouchInput {
                swipe(
                    start = androidx.compose.ui.geometry.Offset(centerX, top + height * 0.68f),
                    end = androidx.compose.ui.geometry.Offset(centerX, top + height * 0.14f),
                    durationMillis = 300L,
                )
            }
            compose.waitForIdle()
        }
    }

    private fun scrollMatchToTop() {
        repeat(2) {
            compose.onRoot().performTouchInput {
                swipe(
                    start = androidx.compose.ui.geometry.Offset(centerX, top + height * 0.25f),
                    end = androidx.compose.ui.geometry.Offset(centerX, top + height * 0.88f),
                    durationMillis = 300L,
                )
            }
            compose.waitForIdle()
        }
    }

    private fun capture(name: String) {
        compose.runOnUiThread {
            val c = controller()
            c.clearNotice(c.ui.noticeSeq)
        }
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File(shotsDir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("M2_REAL_SCREENSHOT=" + out.absolutePath)
        bmp.recycle()
    }

    private fun dismissInitialSideSheet() {
        waitText("纸上五子棋")
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun switchThemeAndReturn(tabText: String) {
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithText("外观与显示").performClick()
        waitText("主题")
        compose.onNodeWithText(tabText).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")
        compose.waitForIdle()
    }

    private fun firstEmpty(c: MatchController, preferred: List<Pair<Int, Int>>): Pair<Int, Int> {
        val st = c.gameState
        for (p in preferred) {
            if (st.inBoard(p.first, p.second) && st.stoneAt(p.first, p.second) == GameState.EMPTY) return p
        }
        for (y in 0 until st.rows) for (x in 0 until st.cols) {
            if (st.stoneAt(x, y) == GameState.EMPTY) return x to y
        }
        error("棋盘已满")
    }

    private fun tapAndWaitAiRound(preferred: List<Pair<Int, Int>>, expectedStones: Int, label: String) {
        val c = controller()
        var tapped: Pair<Int, Int>? = null
        compose.runOnUiThread {
            val p = firstEmpty(c, preferred)
            tapped = p
            c.onBoardTapped(p.first, p.second)
        }
        waitReal("$label（点击 $tapped）", 30_000) {
            !c.ui.autoBusy && c.ui.stoneCount == expectedStones && c.ui.recommendation != null
        }
    }

    private fun placeManual(points: List<Triple<Int, Int, Int>>) {
        val c = controller()
        compose.runOnUiThread {
            for ((x, y, color) in points) {
                c.setEntryColor(color)
                c.onBoardTapped(x, y)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun captureRealAutoMatchLightDarkRectangleAndSizes() {
        assumeTrue("需要 RAPFI_TEST_BINARY 指向宿主 x64 Rapfi", envRule.rapfi != null)
        waitText("纸上五子棋")
        // 首次启动的执棋方玻璃弹层
        capture("m2-real-light-side-sheet.png")
        dismissInitialSideSheet()

        val c = controller()
        compose.runOnUiThread {
            c.setStrength(Strength.EASY)
            c.selectSide(GameState.BLACK)
        }
        waitReal("真实 Rapfi 自动落下黑棋首手", 20_000) {
            !c.ui.autoBusy && c.ui.stoneCount == 1 && c.ui.recommendation != null
        }
        assertTrue(c.ui.resultText.contains("Rapfi 整盘精确分析") || c.ui.resultText.contains("分段适配"))
        println("M2_REAL_AUTO_OPENING=" + c.ui.resultText.replace('\n', ' '))
        capture("m2-real-light-auto-black-opening.png")

        tapAndWaitAiRound(listOf(8 to 8, 8 to 7, 7 to 8, 9 to 9), 3, "白棋录入 + 黑棋应手")
        tapAndWaitAiRound(listOf(7 to 8, 9 to 8, 8 to 7, 6 to 9), 5, "第二轮白棋 + 黑棋应手")
        tapAndWaitAiRound(listOf(9 to 8, 7 to 9, 9 to 7, 6 to 8), 7, "第三轮白棋 + 黑棋应手")
        assertEquals(7, c.ui.stoneCount)
        println("M2_REAL_AUTO_MOVES=" + c.gameState.stones().joinToString(";"))
        println("M2_REAL_AUTO_RESULT=" + c.ui.resultText.replace('\n', ' '))
        capture("m2-real-light-match.png")

        // 模式切换菜单（玻璃）
        compose.onNodeWithContentDescription("对局菜单").performClick()
        waitText("进入完整对局（V2）")
        capture("m2-real-light-match-menu.png")
        pressBack()
        waitNoText("进入完整对局（V2）")

        // 深色主题（通过设置页真实切换）
        switchThemeAndReturn("深色")
        waitReal("深色对局应保留棋局", 5_000) { c.ui.stoneCount == 7 }
        capture("m2-real-dark-match.png")

        // 12×18 矩形棋盘（自动模式真实 AI，保留当前模式设置）
        compose.runOnUiThread { c.applyBoardSize(12, 18) }
        waitReal("矩形棋盘切换后应自动重新开局", 20_000) {
            c.ui.cols == 12 && c.ui.rows == 18 && !c.ui.autoBusy && c.ui.stoneCount == 1
        }
        tapAndWaitAiRound(listOf(5 to 6, 6 to 7, 4 to 5, 7 to 8), 3, "12×18 矩形白棋 + 黑棋应手")
        tapAndWaitAiRound(listOf(7 to 5, 8 to 6, 5 to 8, 6 to 4), 5, "12×18 第二轮")
        capture("m2-real-dark-board-12x18.png")

        // 9×9 小棋盘 + 40×40 大棋盘（专业模式手动录入，用于展示尺寸与坐标密度）
        compose.runOnUiThread {
            c.switchToProMode()
            c.applyBoardSize(9, 9)
        }
        compose.waitForIdle()
        placeManual(
            listOf(
                Triple(4, 4, GameState.BLACK), Triple(3, 3, GameState.WHITE),
                Triple(5, 5, GameState.BLACK), Triple(5, 3, GameState.WHITE),
                Triple(3, 5, GameState.BLACK),
            ),
        )
        capture("m2-real-dark-board-9x9.png")

        compose.runOnUiThread { c.applyBoardSize(40, 40) }
        compose.waitForIdle()
        placeManual(
            listOf(
                Triple(19, 19, GameState.BLACK), Triple(20, 20, GameState.WHITE),
                Triple(18, 20, GameState.BLACK), Triple(21, 19, GameState.WHITE),
                Triple(20, 18, GameState.BLACK),
            ),
        )
        capture("m2-real-dark-board-40x40.png")
        compose.onNodeWithContentDescription("放大棋盘").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("放大棋盘").performClick()
        compose.waitForIdle()
        capture("m2-real-dark-board-40x40-zoomed.png")

        // 浅色主题下再次展示 12×18 矩形棋盘（完整滚动页）
        switchThemeAndReturn("浅色")
        compose.runOnUiThread { c.applyBoardSize(12, 18) }
        compose.waitForIdle()
        placeManual(
            listOf(
                Triple(5, 8, GameState.BLACK), Triple(6, 9, GameState.WHITE),
                Triple(5, 9, GameState.BLACK), Triple(6, 8, GameState.WHITE),
                Triple(6, 10, GameState.BLACK), Triple(7, 7, GameState.WHITE),
            ),
        )
        capture("m2-real-light-board-12x18.png")
        compose.onRoot().performTouchInput {
            swipe(start = androidx.compose.ui.geometry.Offset(centerX, bottom * 0.72f), end = androidx.compose.ui.geometry.Offset(centerX, top + height * 0.18f), durationMillis = 300L)
        }
        compose.waitForIdle()
        capture("m2-real-light-board-12x18-bottom.png")
    }

    @Test
    fun captureRealAiWhiteFlow() {
        assumeTrue("需要 RAPFI_TEST_BINARY 指向宿主 x64 Rapfi", envRule.rapfi != null)
        dismissInitialSideSheet()
        val c = controller()
        compose.runOnUiThread {
            c.setStrength(Strength.EASY)
            c.selectSide(GameState.WHITE)
        }
        compose.waitForIdle()
        assertTrue(c.ui.myColor == GameState.WHITE)
        assertTrue(c.ui.resultText.contains("请录入对方（黑棋）"))
        capture("m2-real-light-ai-white-waiting.png")

        tapAndWaitAiRound(listOf(7 to 7, 6 to 6, 8 to 8, 7 to 8), 2, "AI 执白首轮")
        assertEquals(GameState.BLACK, c.gameState.history[0].color)
        assertEquals(GameState.WHITE, c.gameState.history[1].color)
        tapAndWaitAiRound(listOf(6 to 7, 5 to 7, 7 to 6, 8 to 7), 4, "AI 执白第二轮")
        assertEquals(GameState.BLACK, c.gameState.history[2].color)
        assertEquals(GameState.WHITE, c.gameState.history[3].color)
        println("M2_REAL_AI_WHITE_MOVES=" + c.gameState.stones().joinToString(";"))
        println("M2_REAL_AI_WHITE_RESULT=" + c.ui.resultText.replace('\n', ' '))
        capture("m2-real-light-ai-white.png")
    }

    @Test
    fun captureBoardOpsAndGestures() {
        // 本用例不依赖 AI 引擎：专业模式手动录入 + 真实 Compose/AndroidView 触摸交互。
        waitText("纸上五子棋")
        dismissInitialSideSheet()
        val c = controller()
        compose.runOnUiThread {
            c.switchToProMode()
            c.applyBoardSize(15, 15)
        }
        compose.waitForIdle()
        placeManual(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.WHITE),
                Triple(9, 9, GameState.BLACK),
            ),
        )
        assertEquals(3, c.ui.stoneCount)
        capture("m2-real-light-ops-before.png")

        // 页面切换后返回：棋局与棋子不丢失
        compose.onNodeWithText("分析").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")
        compose.waitForIdle()
        assertEquals(3, c.ui.stoneCount)
        assertEquals(15, c.ui.cols)

        // 长按中心已有黑棋（15×15 的中心交点 H8 = 7,7）：移除纠错
        val board15 = compose.onNodeWithContentDescription("五子棋棋盘，15×15，当前 3 颗棋子")
        board15.performTouchInput {
            down(center)
        }
        // 推进主线程 Looper 触发 560ms 长按；此时棋子移除导致棋盘无障碍描述变为 2 颗，
        // 因此抬手事件改从根部节点注入同一坐标，避免重新查找已变化的语义节点。
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(640))
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals("长按棋子应移除纠错，且不触发普通点击落子", 2, c.ui.stoneCount)
        capture("m2-real-light-ops-longpress.png")

        // 悔棋一手（滚动到底部，确保操作按钮位于悬浮导航上方可点击）
        scrollMatchToBottom()
        compose.onNodeWithText("悔棋一手").performClick()
        compose.waitForIdle()
        assertEquals(1, c.ui.stoneCount)
        scrollMatchToTop()
        capture("m2-real-light-ops-undo.png")

        // 40×40 棋盘：放大按钮 + Compose/AndroidView 单指拖动 + 适应复位
        compose.runOnUiThread { c.applyBoardSize(40, 40) }
        compose.waitForIdle()
        placeManual(
            listOf(
                Triple(19, 19, GameState.BLACK), Triple(20, 20, GameState.WHITE),
                Triple(18, 20, GameState.BLACK), Triple(21, 19, GameState.WHITE),
                Triple(20, 18, GameState.BLACK),
            ),
        )
        compose.waitForIdle()
        compose.onNodeWithContentDescription("放大棋盘").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("放大棋盘").performClick()
        compose.waitForIdle()
        val zoomed = c.savedViewport
        assertNotNull(zoomed)
        assertTrue("两档放大后 zoom 应大于 1.6，实际=${zoomed!!.zoom}", zoomed.zoom > 1.6f)
        capture("m2-real-light-ops-zoom.png")

        val board40 = compose.onNodeWithContentDescription("五子棋棋盘，40×40，当前 5 颗棋子")
        val panBefore = c.savedViewport!!
        board40.performTouchInput {
            swipe(
                start = center,
                end = center + Offset(120f, 90f),
                durationMillis = 260L,
            )
        }
        compose.waitForIdle()
        val panAfter = c.savedViewport
        println("M2_BOARD_GESTURE before=$panBefore after=$panAfter")
        assertNotNull(panAfter)
        assertTrue(
            "放大后单指拖动应更新 pan（不能被页面滚动吞掉）",
            kotlin.math.abs(panAfter!!.panX - panBefore.panX) > 1f ||
                kotlin.math.abs(panAfter.panY - panBefore.panY) > 1f,
        )
        assertEquals("拖动不得改变棋盘缩放倍率", panBefore.zoom, panAfter.zoom, 0.001f)
        capture("m2-real-light-ops-panned.png")

        // 适应复位
        compose.onNodeWithText("适应").performClick()
        compose.waitForIdle()
        val reset = c.savedViewport
        assertNotNull(reset)
        assertTrue("适应后应回到 100%", reset!!.zoom <= 1.01f)
        capture("m2-real-light-ops-reset.png")
    }

    @Test
    fun captureRealProAnalysisFlow() {
        assumeTrue("需要 RAPFI_TEST_BINARY 指向宿主 x64 Rapfi", envRule.rapfi != null)
        dismissInitialSideSheet()
        val c = controller()
        compose.runOnUiThread { c.switchToProMode() }
        waitText("专业分析")
        placeManual(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 7, GameState.WHITE),
                Triple(6, 7, GameState.BLACK), Triple(8, 8, GameState.WHITE),
            ),
        )
        // 打开档位弹层并选择 Instant（真实 Rapfi 单引擎预算）
        compose.onNodeWithText("档位 Standard").performClick()
        waitText("分析档位")
        capture("m2-real-light-tier-sheet.png")
        compose.onNodeWithContentDescription("思考档位 低").performClick()
        compose.waitForIdle()
        assertEquals(AnalysisTier.INSTANT, c.ui.proTier)
        compose.onAllNodesWithContentDescription("关闭")[0].performClick()
        compose.waitForIdle()

        compose.onNodeWithText("开始分析").performClick()
        val sawAnalyzing = run {
            val deadline = System.nanoTime() + 3_000_000_000L
            var hit = false
            while (System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                if (c.ui.proBusy && (c.ui.proStep > 0 || c.ui.proProgressDetail.isNotBlank())) {
                    hit = true
                    break
                }
                Thread.sleep(15L)
            }
            hit
        }
        if (sawAnalyzing) {
            capture("m2-real-light-pro-analyzing.png")
        }
        waitReal("真实 Rapfi 专业分析应完成", 30_000) {
            !c.ui.proBusy && c.ui.recommendation != null && c.ui.proResult?.partial == false
        }
        val result = c.ui.proResult
        assertNotNull(result)
        val best = result!!.best
        assertNotNull("真实 Rapfi 应返回首选候选", best)
        assertTrue("候选应标注真实来源：${best!!.sources}", best.sources.any { it.contains("Rapfi") })
        println("M2_REAL_PRO_CANDIDATES=" + result.candidates.joinToString(" | ") { "${it.rank}:${it.coord}:${it.sources}:${it.evalText}" })
        println("M2_REAL_PRO_RESULT=" + c.ui.resultText.replace('\n', ' '))
        capture("m2-real-light-pro-top.png")

        scrollMatchToBottom()
        capture("m2-real-light-pro-status.png")
        capture("m2-real-light-pro-bottom.png")

        // 清空确认弹层
        compose.onNodeWithText("清空").performClick()
        waitText("清空棋盘")
        capture("m2-real-light-clear-confirm.png")
        pressBack()
        waitNoText("清空棋盘")

        // 深色主题保留专业分析结果
        scrollMatchToTop()
        switchThemeAndReturn("深色")
        scrollMatchToBottom()
        capture("m2-real-dark-pro-bottom.png")
        scrollMatchToTop()
        capture("m2-real-dark-pro-top.png")
    }

    private class RealEngineScreenshotEnvRule : ExternalResource() {
        lateinit var app: android.app.Application
        var rapfi: File? = null

        override fun before() {
            app = ApplicationProvider.getApplicationContext()
            app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
            app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE).edit().clear().commit()
            ProStore.clearAnalysisForBoardChange()
            ProStore.liveReview = null
            ProStore.liveReviewLabel = ""
            EngineAssets.testReadyOverride = null
            EngineAssets.installBundledFallback(app)
            val raw = System.getProperty("rapfi.test.binary") ?: System.getenv("RAPFI_TEST_BINARY")
            val bin = raw?.let { File(it) }?.takeIf { it.isFile && it.canExecute() }
            rapfi = bin
            MatchController.resetFactoriesForTest()
            MatchController.engineFactory = { ctx ->
                if (bin != null) RapfiEngine(ctx, binaryOverride = bin, engineDirOverride = EngineAssets.engineDir(ctx))
                else RapfiEngine(ctx)
            }
            MatchController.proRunnerFactory = { ctx ->
                val primary = if (bin != null) RapfiEngine(ctx, binaryOverride = bin, engineDirOverride = EngineAssets.engineDir(ctx)) else RapfiEngine(ctx)
                // INSTANT 档位为单引擎 Rapfi 主分析；真实的 ProAnalysisOrchestrator 与 Rapfi 进程。
                val orchestrator = ProAnalysisOrchestrator(ctx, primary, emptyList())
                object : ProAnalysisRunner {
                    override suspend fun analyze(
                        state: GameState,
                        tier: AnalysisTier,
                        onProgress: (com.papergomoku.engine.ProProgress) -> Unit,
                        onPartial: (com.papergomoku.model.ProAnalysisResult) -> Unit,
                    ) = orchestrator.analyze(state, tier, onProgress, onPartial)
                }
            }
        }

        override fun after() {
            MatchController.resetFactoriesForTest()
            EngineAssets.testReadyOverride = null
            ProStore.clearAnalysisForBoardChange()
            ProStore.liveReview = null
            ProStore.liveReviewLabel = ""
        }
    }
}