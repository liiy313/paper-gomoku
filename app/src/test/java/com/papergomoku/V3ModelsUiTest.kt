package com.papergomoku

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelStatus
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ThreatDetector
import com.papergomoku.service.ProStore
import com.papergomoku.ui.ManagerActivity
import com.papergomoku.v3.ShellActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.File
import java.nio.file.Files

/**
 * M4 模型管理页 UI 交互测试（Robolectric SDK 35 NATIVE，非真机）。
 * 文件系统使用宿主真实 GGUF 的只读符号链接 + 真实 meta 签名，让 ModelDownloadManager.status 真实判定 READY/PARTIAL。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3ModelsUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private val modelsDir: File
        get() = File(
            System.getenv("LLM_TEST_MODELS_DIR")
                ?: File(System.getProperty("java.io.tmpdir"), "paper-gomoku-test-models").absolutePath
        )

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        for (name in listOf("paper_gomoku", "paper_gomoku_pro", "paper_gomoku_llm", "paper_gomoku_v3_ui")) {
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        ProStore.liveReview = null
        ProStore.updateBoard(GameState(15, 15))
        File(ctx.filesDir, "llm-models").deleteRecursively()
    }

    @After
    fun tearDown() {
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        ProStore.liveReview = null
        val ctx: Context = ApplicationProvider.getApplicationContext()
        File(ctx.filesDir, "llm-models").deleteRecursively()
    }

    private fun waitText(text: String, timeoutMs: Long = 6_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(10)
        }
        throw AssertionError("等待文本超时：$text")
    }

    private fun waitCondition(message: String, timeoutMs: Long = 6_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError(message)
    }

    private fun dismissInitialSideSheetIfOpen() {
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    private fun openModels() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("模型").performClick()
        waitText("模型协作状态")
    }

    private fun prepareReady(spec: LocalModelSpec) {
        val source = File(modelsDir, spec.fileName)
        check(source.isFile) { "缺少宿主真实模型：${source.absolutePath}" }
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val dir = File(ctx.filesDir, "llm-models").apply { mkdirs() }
        val target = File(dir, spec.fileName)
        target.delete()
        Files.createSymbolicLink(target.toPath(), source.toPath())
        File(dir, spec.id + ".meta").writeText(ModelDownloadManager(ctx).metaSignature(spec))
    }

    private fun preparePartial(spec: LocalModelSpec, bytes: Int) {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val dir = File(ctx.filesDir, "llm-models").apply { mkdirs() }
        File(dir, spec.fileName + ".part").writeBytes(ByteArray(bytes) { 1 })
    }

    private fun hasText(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun modelsPageShowsThreeRealModelsAndSeparatesStates() {
        prepareReady(ModelCatalog.models[0])
        preparePartial(ModelCatalog.models[1], 4096)
        // MiniCPM 保持未下载
        compose.activity.modelsControllerForTest.refresh()
        openModels()

        assertTrue(hasText("Qwen2.5-1.5B-Instruct"))
        assertTrue(hasText("DeepSeek-R1-Distill-Qwen-1.5B"))
        assertTrue(hasText("MiniCPM4-0.5B-QAT (Int4)"))
        assertTrue(hasText("主力语言模型"))
        assertTrue(hasText("独立审查语言模型"))
        assertTrue(hasText("补充分析语言模型"))
        assertTrue(hasText("881"))
        assertTrue(hasText("已安装 1/3"))
        assertTrue(hasText("已加载 0"))
        assertTrue(hasText("推理中 0"))
        assertTrue(hasText("已校验"))
        assertTrue(hasText("已暂停"))
        assertTrue(hasText("未下载"))
        assertTrue(hasText("未加载"))
        assertTrue(hasText("空闲"))
        assertTrue(hasText("SHA-256"))
        assertTrue(hasText("尚无真实分析结果"))
        assertTrue(hasText("对话/解释"))
        assertTrue(hasText("Rapfi 评价 + Qwen 叙述"))
        assertTrue(hasText("分歧审查"))
        // 未加载时不得出现真实内存数据。
        assertFalse(hasText("峰值 RSS"))
        // 三个模型卡片的状态分别对应真实文件状态。
        val c = compose.activity.modelsControllerForTest
        assertEquals(ModelStatus.READY, c.modelState(ModelCatalog.QWEN_ID)?.status)
        assertEquals(ModelStatus.PARTIAL, c.modelState(ModelCatalog.DEEPSEEK_ID)?.status)
        assertEquals(ModelStatus.NOT_DOWNLOADED, c.modelState(ModelCatalog.MINICPM_ID)?.status)
    }

    @Test
    fun darkThemeKeepsModelsPageReadableAndConsistent() {
        prepareReady(ModelCatalog.models[2])
        compose.activity.modelsControllerForTest.refresh()
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithText("外观与显示").performClick()
        waitText("深色")
        compose.onNodeWithText("深色").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("模型").performClick()
        waitText("模型协作状态")
        assertTrue(hasText("MiniCPM4-0.5B-QAT (Int4)"))
        assertTrue(hasText("已安装 1/3"))
        assertTrue(hasText("已校验"))
        assertTrue(hasText("模型协作状态"))
        assertTrue(hasText("本地离线"))
    }

    @Test
    fun deleteRequiresSecondConfirmationAndExplainsImpact() {
        prepareReady(ModelCatalog.models[2])
        compose.activity.modelsControllerForTest.refresh()
        openModels()
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val modelFile = File(ctx.filesDir, "llm-models/${ModelCatalog.models[2].fileName}")
        assertTrue(modelFile.exists())

        compose.onNodeWithContentDescription("MiniCPM4-0.5B-QAT (Int4) 更多操作").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitText("模型操作")
        assertTrue(hasText("重新校验 SHA-256"))
        assertTrue(hasText("加载验证（真实 llama-cli 进程）"))
        assertTrue(hasText("小样本实测评分（两道真实题）"))
        assertTrue(hasText("重新下载 / 更新"))
        assertTrue(hasText("打开完整 V2 管理器"))

        compose.onNodeWithText("删除模型").performScrollTo().performClick()
        waitText("可能影响以下 AI 功能")
        assertTrue(hasText("补充分析模型缺失"))
        assertTrue(hasText("不会删除棋力引擎、棋谱或其他模型"))
        assertTrue("仅打开二次确认时不得删除模型", modelFile.exists())

        compose.onNodeWithText("取消").performClick()
        waitCondition("取消后确认弹层应消失") { !hasText("可能影响以下 AI 功能") }
        assertTrue(modelFile.exists())
        assertEquals(ModelStatus.READY, compose.activity.modelsControllerForTest.modelState(ModelCatalog.MINICPM_ID)?.status)

        compose.onNodeWithContentDescription("MiniCPM4-0.5B-QAT (Int4) 更多操作").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitText("模型操作")
        compose.onNodeWithText("删除模型").performScrollTo().performClick()
        waitText("可能影响以下 AI 功能")
        compose.onNodeWithText("确认删除").performScrollTo().performClick()
        waitCondition("确认删除后模型文件应被真实删除", timeoutMs = 8_000) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            !modelFile.exists() &&
                compose.activity.modelsControllerForTest.modelState(ModelCatalog.MINICPM_ID)?.status == ModelStatus.NOT_DOWNLOADED
        }
        assertFalse(File(ctx.filesDir, "llm-models/${ModelCatalog.models[2].id}.meta").exists())
        assertTrue(hasText("已删除 MiniCPM4-0.5B-QAT (Int4)"))
    }

    @Test
    fun collaborationShowsOnlyActualProStoreParticipants() {
        prepareReady(ModelCatalog.models[0])
        val tactical = ThreatDetector.analyze(15, 15, emptyList(), GameState.BLACK)
        ProStore.result = ProAnalysisResult(
            id = 2L,
            cols = 15,
            rows = 15,
            analyzingColor = GameState.BLACK,
            tier = AnalysisTier.HIGH,
            createdAt = 1_700_000_000_000L,
            candidates = emptyList(),
            engineOpinions = emptyList(),
            divergence = false,
            divergenceNote = "",
            verificationNotes = emptyList(),
            threats = tactical,
            advantageColor = null,
            advantageText = "",
            evalText = null,
            winRate = null,
            llmOpinions = listOf(
                LlmOpinion(role = "主力", modelId = ModelCatalog.QWEN_ID, modelName = "Qwen2.5-1.5B-Instruct", available = true, text = "ok", elapsedMs = 1000, tokensPerSec = 10.0),
                LlmOpinion(role = "独立审查", modelId = ModelCatalog.DEEPSEEK_ID, modelName = "DeepSeek-R1-Distill-Qwen-1.5B", available = false, error = "未调用"),
                LlmOpinion(role = "补充分析", modelId = ModelCatalog.MINICPM_ID, modelName = "MiniCPM4-0.5B-QAT (Int4)", available = false, error = "未调用"),
            ),
            stageNotes = emptyList(),
            elapsedMsTotal = 2000,
            resourceNote = "",
            partial = false,
            cancelled = false,
        )
        compose.activity.modelsControllerForTest.refresh()
        openModels()
        assertTrue(hasText("本次分析已参与（High）"))
        assertTrue(hasText("本次分析未参与：未调用"))
        assertTrue(hasText("实际参与：Qwen2.5-1.5B-Instruct"))
        assertFalse(hasText("实际参与：Qwen2.5-1.5B-Instruct、DeepSeek"))
    }

    @Test
    fun legacyManagerEntryAndEngineSegmentRemainReachable() {
        openModels()
        compose.onNodeWithText("打开完整 V2 管理器（排行榜与引擎测试）").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertNotNull("模型页应保留完整 V2 管理器入口", intent)
        assertEquals(ManagerActivity::class.java.name, intent.component?.className)
    }
}