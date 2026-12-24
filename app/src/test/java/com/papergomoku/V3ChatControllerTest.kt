package com.papergomoku

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.v3.chat.ChatController
import com.papergomoku.v3.chat.ChatGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 问棋功能的真实行为测试：验证模型就绪状态、真实生成调用、没有模型时诚实报错、会话持久化。
 * 注入假推理器只用于避免单测启动 1GB 模型；生产路径始终是 LlamaChatGenerator → llama-cli。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V3ChatControllerTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private class FakeGenerator(
        var ready: Boolean = true,
        var reply: String = "可以先观察中央区域的连接，再决定下一步。",
    ) : ChatGenerator {
        var calls = 0
        var lastPrompt: String? = null
        var lastSystem: String? = null
        var lastMaxTokens: Int? = null
        var lastTimeoutMs: Long? = null
        override fun isAvailable(spec: LocalModelSpec): Boolean = ready
        override suspend fun generate(
            spec: LocalModelSpec,
            system: String,
            prompt: String,
            maxTokens: Int,
            timeoutMs: Long,
            threads: Int,
            isCancelled: () -> Boolean,
        ): LlamaCli.LlmRunResult {
            calls++
            lastSystem = system
            lastPrompt = prompt
            lastMaxTokens = maxTokens
            lastTimeoutMs = timeoutMs
            return LlamaCli.LlmRunResult(reply, elapsedMs = 12, generationTps = 18.5, promptTokensPerSec = 44.0, peakRssMb = 128)
        }
    }

    @Before
    fun setUp() {
        app.getSharedPreferences("paper_gomoku_v3_chat", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        app.getSharedPreferences("paper_gomoku_v3_chat", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun await(block: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!block() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("等待聊天推理结束超时", block())
    }

    @Test
    fun realModelStatusGenerationAndPersistence() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fake = FakeGenerator()
            val controller = ChatController(app, scope, generator = fake)
            val spec = ModelCatalog.models.first()
            assertTrue("应刷新出注入的真实模型", spec.id in controller.ui.readyModelIds)
            assertEquals(spec.id, controller.ui.selectedModelId)
            controller.updateInput("现在应该下哪里？")
            controller.send("现在应该下哪里？", GameState(15, 15), AnalysisTier.HIGH)
            await { !controller.ui.generating }
            assertEquals(1, fake.calls)
            assertNotNull("必须把当前棋盘上下文交给模型", fake.lastPrompt)
            assertTrue("提示词应包含棋盘或问题", fake.lastPrompt!!.contains("现在应该下哪里"))
            assertEquals(2, controller.ui.messages.size)
            assertEquals("user", controller.ui.messages[0].role)
            assertEquals("assistant", controller.ui.messages[1].role)
            assertTrue(controller.ui.messages[1].text.contains("中央区域"))
            assertTrue("必须展示真实模型名", controller.ui.messages[1].modelName == spec.displayName)
            assertTrue("必须展示实测元信息", controller.ui.messages[1].meta?.contains(spec.displayName) == true)
            controller.dispose()

            val restored = ChatController(app, scope, generator = fake)
            assertEquals("重启后应恢复会话", 2, restored.ui.messages.size)
            assertEquals("现在应该下哪里？", restored.ui.messages[0].text)
            restored.clearConversation()
            assertEquals(0, restored.ui.messages.size)
            val empty = ChatController(app, scope, generator = fake)
            assertEquals("清空后应持久化为空会话", 0, empty.ui.messages.size)
            empty.dispose()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun noInstalledModelHonestErrorAndNoFakeReply() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fake = FakeGenerator(ready = false)
            val controller = ChatController(app, scope, generator = fake)
            assertTrue(controller.ui.readyModelIds.isEmpty())
            assertTrue(controller.ui.selectedModelId == null)
            controller.send("请解释局面", GameState(15, 15), AnalysisTier.STANDARD)
            assertEquals(0, fake.calls)
            assertFalse(controller.ui.generating)
            assertTrue(controller.ui.error?.contains("尚未下载") == true)
            assertTrue("没有模型时不应出现假回复", controller.ui.messages.isEmpty())
            controller.dispose()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun identityUsesSelectedModelMetadataWithoutCallingAnotherModel() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fake = FakeGenerator()
            val controller = ChatController(app, scope, generator = fake)
            assertEquals("未保存选择时优先 Qwen 主力", ModelCatalog.QWEN_ID, controller.ui.selectedModelId)
            controller.send("你是什么模型？", GameState(15, 15), AnalysisTier.STANDARD)
            assertEquals(0, fake.calls)
            assertEquals(2, controller.ui.messages.size)
            val answer = controller.ui.messages[1]
            assertEquals(ModelCatalog.QWEN_ID, answer.modelId)
            assertTrue(answer.text.contains("Qwen2.5-1.5B-Instruct"))
            assertTrue(answer.text.contains("Q3_K_M"))
            assertTrue(answer.text.contains("只使用你选择的这个模型"))
            assertFalse(controller.ui.generating)
            controller.dispose()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun deepSeekChatKeepsNativeTemplateInstructionsAndFormalAnswerBudget() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fake = FakeGenerator(reply = "你好！有什么可以帮你？")
            val controller = ChatController(app, scope, generator = fake)
            controller.selectModel(ModelCatalog.DEEPSEEK_ID)
            assertEquals(ModelCatalog.DEEPSEEK_ID, controller.ui.selectedModelId)
            controller.send("你好", GameState(15, 15), AnalysisTier.STANDARD)
            await { !controller.ui.generating }
            assertEquals(1, fake.calls)
            assertEquals(512, fake.lastMaxTokens)
            assertEquals(100_000L, fake.lastTimeoutMs)
            assertTrue(fake.lastSystem?.contains("</think>") == true)
            assertEquals("你好！有什么可以帮你？", controller.ui.messages.last().text)
            assertTrue(controller.ui.error == null)
            controller.dispose()
        } finally {
            scope.cancel()
        }
    }
}