package com.papergomoku

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.BlupigEngine
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.PentaZenEngine
import com.papergomoku.engine.PentaZenGroup
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.VerifierSlot
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.service.CoachService
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemSnapshot
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.analysis.AnalysisRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.nio.file.Files
import java.util.Locale

/**
 * M3 分析页真实引擎/真实模型截图与验收证据。
 *
 * 来源声明：全部画面由 Robolectric SDK 35 NATIVE graphics、w360dp-h800dp-xxhdpi (1080×2400)
 * 渲染同一套 V3 Compose UI；引擎为宿主 x64 真实 Rapfi / PentaZen15 / Blupig 进程，
 * 语言模型为宿主 x64 真实 llama-cli + GGUF 权重。不是一加 15 真机截图，也不是设计稿。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3AnalysisRealScreenshotTest {

    private val envRule = RealAnalysisEnvRule()
    private val composeRule = createAndroidComposeRule<ShellActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(envRule).around(composeRule)

    private val shotsDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots-m3-real").apply { mkdirs() }

    private val evidenceFile: File
        get() = File(
            System.getProperty("m3.screenshot.evidence")
                ?: System.getenv("M3_SCREENSHOT_EVIDENCE")
                ?: File(System.getProperty("user.dir"), "build/m3-real-screenshot-evidence.txt").absolutePath
        ).apply { parentFile?.mkdirs() }

    private fun log(line: String) {
        println(line)
        evidenceFile.appendText(line + "\n")
    }

    private fun waitText(text: String, timeoutMs: Long = 8_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        throw AssertionError("等待文本超时：$text")
    }

    private fun waitReal(message: String, timeoutMs: Long = 60_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) {
                composeRule.waitForIdle()
                return
            }
            Thread.sleep(25L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
        assertTrue(message, condition())
    }

    private fun dismissInitialSideSheetIfOpen() {
        composeRule.waitForIdle()
        val closeNodes = composeRule.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            composeRule.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            composeRule.waitForIdle()
        }
    }

    private fun openAnalysis() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        composeRule.onNodeWithText("分析").performClick()
        waitText("棋局分析")
    }

    private fun controller(): AnalysisController = composeRule.activity.analysisControllerForTest

    private fun capture(name: String) {
        composeRule.waitForIdle()
        val bmp = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val out = File(shotsDir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("M3_SCREENSHOT=" + out.absolutePath)
        bmp.recycle()
    }

    private fun scrollContentUp(times: Int = 1) {
        repeat(times) {
            composeRule.onRoot().performTouchInput {
                // 从页面左侧留白区域起滑，避免手势落在棋盘上被识别为棋盘拖动
                val x = left + width * 0.02f
                swipe(
                    start = Offset(x, top + height * 0.68f),
                    end = Offset(x, top + height * 0.30f),
                    durationMillis = 320L,
                )
            }
            composeRule.waitForIdle()
        }
    }

    private fun revealSection(text: String, extraUp: Int = 1) {
        composeRule.onNodeWithText(text).performScrollTo()
        composeRule.waitForIdle()
        if (extraUp > 0) scrollContentUp(extraUp)
    }

    private fun scrollToTop() {
        composeRule.onNodeWithText("棋局分析").performScrollTo()
        composeRule.waitForIdle()
    }

    private fun scrollContentDown(times: Int = 1) {
        repeat(times) {
            composeRule.onRoot().performTouchInput {
                // 向下看更多内容 = 手指向上滑；从页面左侧留白起滑避开棋盘
                val x = left + width * 0.02f
                swipe(
                    start = Offset(x, top + height * 0.68f),
                    end = Offset(x, top + height * 0.30f),
                    durationMillis = 320L,
                )
            }
            composeRule.waitForIdle()
        }
    }

    private fun switchTheme(themeLabel: String) {
        composeRule.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        composeRule.onNodeWithText("外观与显示").performClick()
        waitText("主题")
        composeRule.onNodeWithText(themeLabel).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        composeRule.waitForIdle()
    }

    private fun seedPosition(stones: List<Triple<Int, Int, Int>>) {
        val c = controller()
        composeRule.runOnUiThread {
            if (!c.ui.editing) c.toggleEditing()
            c.clearBoard()
            for ((x, y, color) in stones) {
                c.setEditColor(color)
                check(c.onBoardTapped(x, y)) { "落子失败 ($x,$y)" }
            }
            c.toggleEditing()
        }
        composeRule.waitForIdle()
    }

    private fun describeResult(r: ProAnalysisResult): String {
        val ops = r.engineOpinions.joinToString(" | ") { op ->
            val active = op.available && op.x != null && op.y != null
            "${op.engineName}:${if (active) op.coord + "/" + op.evalText + "/d" + op.depth + "/n" + op.nodes else "未参与(" + op.note + ")"}"
        }
        val llms = r.llmOpinions.joinToString(" | ") { o ->
            "${o.role}:${o.modelName}:${if (o.available) "实际推理 ${o.elapsedMs}ms ${o.tokensPerSec?.let { String.format(Locale.US, "%.1f", it) }}tok/s" else "未参与(" + o.error + ")"}"
        }
        return "tier=${r.tier.label} divergence=${r.divergence} note=${r.divergenceNote} " +
            "candidates=${r.candidates.joinToString(",") { "${it.rank}:${it.coord}(${it.sources.joinToString("+")},${it.evalText},d${it.depth})" }} " +
            "ops=$ops llms=$llms elapsed=${r.elapsedMsTotal}ms partial=${r.partial} cancelled=${r.cancelled}"
    }

    @Test
    fun captureStandardAgreementDivergenceAndLightDarkScreens() {
        assumeTrue("需要宿主 x64 三引擎", envRule.ready)
        openAnalysis()
        waitText("档位 Standard")

        // 场景 1：多引擎一致（真实三引擎首选同一 K10）
        seedPosition(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.BLACK),
                Triple(9, 7, GameState.BLACK), Triple(6, 8, GameState.BLACK),
                Triple(8, 7, GameState.WHITE), Triple(8, 9, GameState.WHITE),
                Triple(9, 9, GameState.WHITE), Triple(7, 9, GameState.WHITE),
            ),
        )
        val c = controller()
        composeRule.runOnUiThread { c.startAnalysis() }
        waitReal("Standard 真实三引擎分析应完成", 40_000) { !c.ui.busy && c.ui.result != null && c.ui.resultMatchesPosition }
        val agreement = c.ui.result!!
        assertEquals(AnalysisTier.STANDARD, agreement.tier)
        assertEquals(3, agreement.engineOpinions.count { it.available && it.x != null })
        assertFalse("该固定场景应展示真实一致意见", agreement.divergence)
        log("[M3-SHOT-AGREEMENT] " + describeResult(agreement))
        scrollToTop()
        capture("m3-real-light-standard-agreement-top.png")
        revealSection("多引擎意见")
        capture("m3-real-light-standard-agreement-engines.png")

        // 浅色 -> 深色，分析结果与局面必须保留
        switchTheme("深色")
        scrollToTop()
        capture("m3-real-dark-standard-agreement-top.png")
        revealSection("多引擎意见")
        capture("m3-real-dark-standard-agreement-engines.png")

        // 场景 2：真实引擎分歧（Rapfi/PentaZen→G7，blupig→K11）
        switchTheme("浅色")
        seedPosition(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.BLACK),
                Triple(9, 9, GameState.BLACK), Triple(7, 8, GameState.WHITE),
                Triple(8, 9, GameState.WHITE), Triple(10, 8, GameState.WHITE),
            ),
        )
        composeRule.runOnUiThread { c.startAnalysis() }
        waitReal("分歧场景真实三引擎分析应完成", 40_000) { !c.ui.busy && c.ui.result != null && c.ui.resultMatchesPosition }
        val divergence = c.ui.result!!
        assertEquals(3, divergence.engineOpinions.count { it.available && it.x != null })
        assertTrue("该固定战术局面应展示真实引擎分歧", divergence.divergence)
        assertTrue(divergence.divergenceNote.isNotBlank())
        log("[M3-SHOT-DIVERGENCE] " + describeResult(divergence))
        scrollToTop()
        capture("m3-real-light-standard-divergence-top.png")
        revealSection("多引擎意见")
        capture("m3-real-light-standard-divergence-engines.png")
    }

    @Test
    fun captureHighDeepAnalysisWithRealQwenTierSheetAndDark() {
        assumeTrue("需要宿主 x64 三引擎 + llama-cli + Qwen 模型", envRule.ready && envRule.llmReady)
        openAnalysis()
        waitText("档位 Standard")

        // 档位弹层：展示 Standard/High/Extra High 的真实引擎与三模型说明
        composeRule.onNodeWithContentDescription("选择分析档位").performSemanticsAction(SemanticsActions.OnClick)
        waitText("分析档位")
        waitText("当前思考档位：中 · Standard")
        capture("m3-real-light-tier-sheet.png")
        composeRule.onNodeWithContentDescription("思考档位 高").performSemanticsAction(SemanticsActions.OnClick)
        waitText("档位 High")

        seedPosition(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.WHITE),
                Triple(7, 8, GameState.BLACK), Triple(8, 7, GameState.WHITE),
                Triple(9, 9, GameState.BLACK), Triple(9, 8, GameState.WHITE),
                Triple(10, 7, GameState.BLACK),
            ),
        )
        val c = controller()
        composeRule.runOnUiThread { c.startAnalysis() }
        waitReal("High 深度分析（真实引擎 + 真实 Qwen）应完成", 120_000) {
            !c.ui.busy && c.ui.result != null && c.ui.resultMatchesPosition
        }
        val deep = c.ui.result!!
        assertEquals(AnalysisTier.HIGH, deep.tier)
        assertTrue("High 应有真实引擎意见", deep.engineOpinions.any { it.available && it.x != null })
        val qwen = deep.llmOpinions.firstOrNull()
        assertNotNull(qwen)
        assertTrue("High 档位 Qwen 应实际参与", qwen!!.available && qwen.text.isNotBlank())
        assertTrue("真实模型必须有耗时", (qwen.elapsedMs ?: 0) > 0)
        log("[M3-SHOT-HIGH] " + describeResult(deep))
        scrollToTop()
        capture("m3-real-light-high-board.png")
        scrollContentDown(1)
        capture("m3-real-light-high-top.png")
        revealSection("本地模型解释")
        capture("m3-real-light-high-llm-qwen.png")

        switchTheme("深色")
        scrollToTop()
        capture("m3-real-dark-high-top.png")
        revealSection("本地模型解释")
        capture("m3-real-dark-high-llm-qwen.png")
    }

    @Test
    fun captureReviewAndCoachWithRealRapfiAndQwen() {
        assumeTrue("需要宿主 x64 Rapfi + llama-cli + Qwen 模型", envRule.ready && envRule.llmReady)
        openAnalysis()
        waitText("档位 Standard")
        seedPosition(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.WHITE),
                Triple(7, 8, GameState.BLACK), Triple(8, 7, GameState.WHITE),
                Triple(9, 9, GameState.BLACK), Triple(9, 8, GameState.WHITE),
                Triple(10, 7, GameState.BLACK),
            ),
        )
        val c = controller()
        composeRule.runOnUiThread { c.startAnalysis() }
        waitReal("复盘前 Standard 分析应完成", 40_000) { !c.ui.busy && c.ui.result != null && c.ui.resultMatchesPosition }

        // 棋局复盘：真实 MoveEvaluator + Rapfi + Qwen 叙事
        composeRule.onNodeWithText("棋局复盘").performSemanticsAction(SemanticsActions.OnClick)
        waitText("开始逐步复盘")
        composeRule.onNodeWithText("开始逐步复盘").performSemanticsAction(SemanticsActions.OnClick)
        waitReal("真实逐手复盘应完成", 180_000) { !c.ui.reviewBusy && c.ui.review != null && c.ui.reviewMatchesPosition }
        val report = c.ui.review!!
        assertTrue("应有真实引擎逐手评价", report.engineUsed)
        assertEquals(7, report.totalMoves)
        log("[M3-SHOT-REVIEW] totalMoves=${report.totalMoves} engineUsed=${report.engineUsed} generatedBy=${report.generatedBy} " +
            "accuracyBlack=${report.accuracyBlack} accuracyWhite=${report.accuracyWhite} narrative=${report.llmNarrative?.replace('\n', ' ')?.take(260)}")
        scrollToTop()
        capture("m3-real-light-review-top.png")
        scrollContentDown(1)
        capture("m3-real-light-review-overview.png")

        // 选中第 4 手后的局面，验证棋盘回到历史位置
        composeRule.runOnUiThread { c.selectReviewMove(3) }
        composeRule.waitForIdle()
        assertEquals(4, c.boardState().history.size)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("1 个候选落点", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        scrollToTop()
        capture("m3-real-light-review-move-preview.png")
        composeRule.onNodeWithText("正在查看第 4 手后的局面").performScrollTo()
        composeRule.waitForIdle()
        scrollContentUp(1)
        capture("m3-real-light-review-move-detail.png")

        // AI 教练：真实 Qwen 调用
        composeRule.onNodeWithText("AI 教练").performSemanticsAction(SemanticsActions.OnClick)
        waitText("生成教练讲解")
        composeRule.onNodeWithText("生成教练讲解").performSemanticsAction(SemanticsActions.OnClick)
        waitReal("真实 Qwen 教练讲解应完成", 150_000) { !c.ui.coachBusy && c.ui.coach != null && c.ui.coachMatchesResult }
        val coach = c.ui.coach!!
        assertTrue("教练应引用真实模型或明确规则回退", coach.generatedBy.isNotBlank())
        val bestCoord = c.ui.result?.best?.coord
        assertTrue("教练文本必须引用真实推荐落点或包含规则化推荐原因（$bestCoord）",
            coach.text.contains("为什么推荐") || (bestCoord != null && coach.text.contains(bestCoord)))
        log("[M3-SHOT-COACH] generatedBy=${coach.generatedBy} text=${coach.text.replace('\n', ' ').take(420)}")
        scrollToTop()
        capture("m3-real-light-coach-top.png")
        scrollContentDown(1)
        capture("m3-real-light-coach.png")

        switchTheme("深色")
        scrollToTop()
        scrollContentDown(1)
        capture("m3-real-dark-coach.png")
    }

    private class RealAnalysisEnvRule : ExternalResource() {
        lateinit var app: Application
        var ready = false
        var llmReady = false
        private val snapshot = SystemSnapshot(3600, 8000, false, 30.0, 85, true, false, 4)

        private fun envFile(name: String): File? = (System.getProperty(name.lowercase().replace('_', '.'))
            ?: System.getenv(name))?.let { File(it) }?.takeIf { it.isFile && it.canExecute() }

        private fun envDir(name: String): File? = (System.getProperty(name.lowercase().replace('_', '.'))
            ?: System.getenv(name))?.let { File(it) }?.takeIf { it.isDirectory }

        private fun prepareModelFile(spec: com.papergomoku.llm.LocalModelSpec, srcDir: File) {
            val dm = ModelDownloadManager(app)
            val dir = File(app.filesDir, "llm-models").apply { mkdirs() }
            val target = File(dir, spec.fileName)
            val source = File(srcDir, spec.fileName)
            if (target.exists() || Files.isSymbolicLink(target.toPath())) target.delete()
            Files.createSymbolicLink(target.toPath(), source.toPath())
            File(dir, "${spec.id}.meta").writeText(dm.metaSignature(spec))
        }

        override fun before() {
            app = ApplicationProvider.getApplicationContext()
            app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
            app.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
            app.getSharedPreferences("paper_gomoku_llm", Context.MODE_PRIVATE).edit().clear().commit()
            ProStore.updateBoard(GameState(15, 15))
            ProStore.result = null
            ProStore.review = null
            ProStore.coach = null
            ProStore.liveReview = null
            ProStore.liveReviewLabel = ""
            EngineAssets.installBundledFallback(app)
            EngineAssets.testReadyOverride = true

            val rapfi = envFile("RAPFI_TEST_BINARY")
            val penta = envFile("PENTAZEN15_TEST_BINARY")
            val blupig = envFile("BLUPIG_TEST_BINARY")
            val cli = envFile("LLAMA_CLI_TEST_BINARY")
            val models = envDir("LLM_TEST_MODELS_DIR")
            ready = rapfi != null && penta != null && blupig != null
            llmReady = cli != null && models != null && ModelCatalog.models.all { File(models, it.fileName).isFile }
            if (llmReady) ModelCatalog.models.forEach { prepareModelFile(it, models!!) }

            AnalysisController.resetFactoriesForTest()
            AnalysisController.runnerFactory = { ctx ->
                val primary = RapfiEngine(
                    ctx, binaryOverride = rapfi,
                    engineDirOverride = EngineAssets.engineDir(ctx),
                )
                val slots = if (penta != null && blupig != null) {
                    val pg = PentaZenGroup(ctx, binary15Override = penta)
                    val bg = BlupigEngine(ctx, binaryOverride = blupig, workDirOverride = ctx.filesDir)
                    listOf(
                        VerifierSlot(
                            id = "pentazen", name = PentaZenEngine.ENGINE_NAME,
                            version = "0.4.18 · 15×15", role = "独立验证引擎",
                            engine = pg,
                            compatibility = { c, r, s, a -> pg.compatibility(c, r, s, a) },
                        ),
                        VerifierSlot(
                            id = "blupig", name = BlupigEngine.ENGINE_NAME,
                            version = "gomoku-git · 15–20路", role = "补充分析引擎",
                            engine = bg,
                            compatibility = { c, r, _, _ -> bg.compatibility(c, r) },
                        ),
                    )
                } else emptyList()
                val orchestrator = ProAnalysisOrchestrator(
                    context = ctx,
                    primary = primary,
                    verifiers = slots,
                    llmRunner = LlamaCli(ctx, cli, ModelDownloadManager(ctx)),
                    modelManager = ModelDownloadManager(ctx),
                    settings = ProSettings(ctx),
                    snapshotProvider = { snapshot },
                )
                object : AnalysisRunner {
                    override suspend fun analyze(
                        state: GameState,
                        tier: AnalysisTier,
                        onProgress: (com.papergomoku.engine.ProProgress) -> Unit,
                        onPartial: (ProAnalysisResult) -> Unit,
                    ) = orchestrator.analyze(state, tier, onProgress, onPartial)
                }
            }
            AnalysisController.reviewFactory = { ctx, engineReady ->
                val evaluator = MoveEvaluator(
                    RapfiEngine(ctx, binaryOverride = rapfi, engineDirOverride = EngineAssets.engineDir(ctx)),
                    engineReady,
                )
                ReviewService(
                    evaluator = evaluator,
                    llmRunner = LlamaCli(ctx, cli, ModelDownloadManager(ctx)),
                    modelManager = ModelDownloadManager(ctx),
                    settings = ProSettings(ctx),
                    snapshotProvider = { snapshot },
                )
            }
            AnalysisController.coachFactory = { ctx ->
                CoachService(
                    LlamaCli(ctx, cli, ModelDownloadManager(ctx)),
                    ModelDownloadManager(ctx),
                    ProSettings(ctx),
                    { snapshot },
                )
            }
        }

        override fun after() {
            AnalysisController.resetFactoriesForTest()
            EngineAssets.testReadyOverride = null
        }
    }
}