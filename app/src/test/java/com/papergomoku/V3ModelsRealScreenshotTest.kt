package com.papergomoku

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.ModelRuntime
import com.papergomoku.model.GameState
import com.papergomoku.service.ProStore
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.models.ModelsController
import org.junit.After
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
 * M4 模型页真实状态截图与真实加载证据。
 *
 * 来源声明：全部画面由 Robolectric SDK 35 NATIVE graphics、w360dp-h800dp-xxhdpi (1080×2400) 渲染同一套 V3 Compose UI；
 * 模型文件为宿主真实 GGUF 权重，加载/推理为宿主 x64 真实 llama-cli 进程（真实耗时、真实 /proc 峰值 RSS）。
 * 不是一加 15 真机截图，也不是设计稿。三个模型在截图前均以真实文件长度 + 真实 meta 签名 + SHA-256 目录元数据进入 READY。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3ModelsRealScreenshotTest {

    private val envRule = RealModelsEnvRule()
    private val composeRule = createAndroidComposeRule<ShellActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(envRule).around(composeRule)

    private val shotsDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots-m4-real").apply { mkdirs() }

    private val evidenceFile: File
        get() = File(
            System.getProperty("m4.screenshot.evidence")
                ?: System.getenv("M4_SCREENSHOT_EVIDENCE")
                ?: File(System.getProperty("user.dir"), "build/m4-real-models-evidence.txt").absolutePath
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

    private fun waitReal(message: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) {
                composeRule.waitForIdle()
                shadowOf(Looper.getMainLooper()).idle()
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

    private fun openModels() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        composeRule.onNodeWithText("模型").performClick()
        waitText("模型协作状态")
    }

    private fun capture(name: String) {
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
        val bmp = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val out = File(shotsDir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        log("M4_SCREENSHOT_ROBOLECTRIC=$name path=${out.absolutePath} size=${bmp.width}x${bmp.height}")
        bmp.recycle()
    }

    private fun scrollPageUp(fraction: Float = 0.42f) {
        composeRule.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, height * 0.72f),
                end = Offset(centerX, height * (0.72f - fraction)),
                durationMillis = 420L,
            )
        }
        composeRule.waitForIdle()
    }

    private fun scrollPageDown(fraction: Float = 0.42f) {
        composeRule.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, height * 0.30f),
                end = Offset(centerX, height * (0.30f + fraction)),
                durationMillis = 420L,
            )
        }
        composeRule.waitForIdle()
    }

    private fun scrollToTop() {
        repeat(4) { scrollPageDown() }
    }

    private fun pressBack() {
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    private fun runRealLoad(spec: LocalModelSpec, capturePrefix: String?) {
        val c = composeRule.activity.modelsControllerForTest
        val startedAt = System.currentTimeMillis()
        log("M4_REAL_LOAD_START model=${spec.id} name=${spec.displayName} file=${spec.fileName} size=${spec.sizeBytes} sha256=${spec.sha256}")
        c.loadVerify(spec.id)
        waitReal("等待真实 llama-cli 进程登记活跃：${spec.id}", timeoutMs = 90_000) {
            ModelRuntime.isActive(spec.id) && c.modelState(spec.id)?.inferencing == true
        }
        val activeStart = ModelRuntime.activeStartedAt(spec.id)
        assertNotNull("真实推理应记录活跃开始时间", activeStart)
        log("M4_REAL_LOAD_ACTIVE model=${spec.id} active=true processStartedAt=$activeStart uiInferencing=true")
        if (capturePrefix != null) {
            capture("${capturePrefix}-inferencing.png")
        }
        waitReal("等待真实加载验证完成：${spec.id}", timeoutMs = 120_000) {
            val s = c.modelState(spec.id)
            s != null && !s.loadBusy && s.loadRecord != null && !ModelRuntime.isActive(spec.id)
        }
        val doneAt = System.currentTimeMillis()
        val s = c.modelState(spec.id)!!
        val rec = s.loadRecord!!
        assertFalse("真实进程结束后不应显示正在推理", s.inferencing)
        assertFalse("真实进程结束后不应显示已加载", s.loaded)
        log(
            "M4_REAL_LOAD_DONE model=${spec.id} name=${spec.displayName} " +
                "wallMs=${doneAt - startedAt} elapsedMs=${rec.elapsedMs} peakRssMb=${rec.peakRssMb} " +
                "tokensPerSec=${rec.tokensPerSec?.let { String.format(Locale.US, "%.2f", it) } ?: "null"} " +
                "outputPreview=${rec.outputPreview} note=${s.loadNote}"
        )
        assertNotNull("真实 llama-cli 应报告 /proc 峰值 RSS", rec.peakRssMb)
        assertTrue("真实峰值 RSS 应大于 0", (rec.peakRssMb ?: 0L) > 0L)
    }

    @Test
    fun captureRealThreeModelsLightDarkAndRealInference() {
        assumeTrue("需要宿主 x64 llama-cli 与三个真实 GGUF 模型", envRule.llmReady)
        log("M4_REAL_ENV binary=${envRule.cli?.absolutePath} modelsDir=${envRule.modelsDir?.absolutePath} source=Robolectric SDK35 NATIVE 360x800dp xxhdpi")
        val c = composeRule.activity.modelsControllerForTest
        openModels()
        waitReal("三个真实模型应初始为 READY", timeoutMs = 20_000) {
            ModelCatalog.models.all { c.modelState(it.id)?.status == com.papergomoku.llm.ModelStatus.READY }
        }
        waitText("已安装 3/3")
        waitText("已加载 0")
        waitText("推理中 0")
        capture("m4-real-light-top.png")

        // 真实加载验证 Qwen：截取“已加载 / 正在推理”活跃态与完成后的真实内存状态。
        scrollPageUp()
        runRealLoad(ModelCatalog.models[0], capturePrefix = "m4-real-light-qwen")
        capture("m4-real-light-qwen-loaded.png")
        assertTrue("Qwen 加载完成后应显示真实峰值 RSS", composeRule.onAllNodesWithText("峰值 RSS", substring = true).fetchSemanticsNodes().isNotEmpty())

        // 真实加载验证 DeepSeek。
        scrollPageUp()
        runRealLoad(ModelCatalog.models[1], capturePrefix = null)
        capture("m4-real-light-deepseek-loaded.png")

        // 真实加载验证 MiniCPM。
        scrollPageUp()
        runRealLoad(ModelCatalog.models[2], capturePrefix = "m4-real-light-minicpm")
        scrollPageUp(0.25f)
        capture("m4-real-light-minicpm-loaded.png")

        // 浅色删除二次确认（真实影响说明；仅打开不确认，不删除文件）。
        val miniState = c.modelState(ModelCatalog.models[2].id)!!
        assertTrue(miniState.status == com.papergomoku.llm.ModelStatus.READY)
        composeRule.onNodeWithContentDescription("MiniCPM4-0.5B-QAT (Int4) 更多操作").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitText("模型操作")
        composeRule.onNodeWithText("删除模型").performScrollTo().performClick()
        waitText("可能影响以下 AI 功能")
        capture("m4-real-light-delete-confirm.png")
        composeRule.onNodeWithText("取消").performScrollTo().performClick()
        waitReal("取消后确认弹层应关闭且模型仍在", timeoutMs = 8_000) {
            composeRule.onAllNodesWithText("可能影响以下 AI 功能").fetchSemanticsNodes().isEmpty() &&
                c.modelState(ModelCatalog.models[2].id)?.status == com.papergomoku.llm.ModelStatus.READY
        }

        // 深色主题：同一批真实状态（已校验、真实加载记录、真实内存）。
        composeRule.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        composeRule.onNodeWithText("外观与显示").performClick()
        waitText("深色")
        composeRule.onNodeWithText("深色").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("模型").performClick()
        waitText("模型协作状态")
        waitText("已安装 3/3")
        scrollToTop()
        capture("m4-real-dark-top.png")
        scrollPageUp()
        capture("m4-real-dark-qwen-loaded.png")
        scrollPageUp()
        scrollPageUp()
        capture("m4-real-dark-minicpm-loaded.png")

        // 深色玻璃模型操作弹层。
        composeRule.onNodeWithContentDescription("MiniCPM4-0.5B-QAT (Int4) 更多操作").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitText("模型操作")
        waitText("重新校验 SHA-256")
        capture("m4-real-dark-model-actions.png")
        pressBack()
        log("M4_REAL_SCREENSHOT_TEST_DONE")
    }

    private class RealModelsEnvRule : ExternalResource() {
        lateinit var app: Application
        var llmReady = false
        var cli: File? = null
        var modelsDir: File? = null

        private fun envFile(name: String): File? =
            (System.getProperty(name.lowercase().replace('_', '.')) ?: System.getenv(name))
                ?.let { File(it) }?.takeIf { it.isFile && it.canExecute() }

        private fun envDir(name: String): File? =
            (System.getProperty(name.lowercase().replace('_', '.')) ?: System.getenv(name))
                ?.let { File(it) }?.takeIf { it.isDirectory }

        private fun prepareModelFile(spec: LocalModelSpec, srcDir: File) {
            val dm = ModelDownloadManager(app)
            val dir = File(app.filesDir, "llm-models").apply { mkdirs() }
            val target = File(dir, spec.fileName)
            if (target.exists() || Files.isSymbolicLink(target.toPath())) target.delete()
            Files.createSymbolicLink(target.toPath(), File(srcDir, spec.fileName).toPath())
            File(dir, spec.id + ".meta").writeText(dm.metaSignature(spec))
        }

        override fun before() {
            app = ApplicationProvider.getApplicationContext()
            for (name in listOf("paper_gomoku", "paper_gomoku_pro", "paper_gomoku_llm", "paper_gomoku_v3_ui")) {
                app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }
            ProStore.updateBoard(GameState(15, 15))
            ProStore.result = null
            ProStore.review = null
            ProStore.coach = null
            ProStore.liveReview = null
            ProStore.liveReviewLabel = ""
            ModelRuntime.resetForTest()
            File(app.filesDir, "llm-models").deleteRecursively()

            cli = envFile("LLAMA_CLI_TEST_BINARY")
            modelsDir = envDir("LLM_TEST_MODELS_DIR")
            llmReady = cli != null && modelsDir != null && ModelCatalog.models.all { File(modelsDir, it.fileName).isFile }
            if (llmReady) {
                ModelCatalog.models.forEach { prepareModelFile(it, modelsDir!!) }
            }
            ModelsController.resetFactoryForTest()
            ModelsController.llmFactory = { ctx ->
                LlamaCli(ctx, cli, ModelDownloadManager(ctx))
            }
        }

        override fun after() {
            ModelsController.resetFactoryForTest()
            ModelRuntime.resetForTest()
            if (::app.isInitialized) {
                File(app.filesDir, "llm-models").deleteRecursively()
            }
        }
    }
}