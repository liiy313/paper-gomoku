package com.papergomoku

import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.v3.chat.ChatContextBuilder
import com.papergomoku.v3.chat.ChatMessage
import com.papergomoku.v3.chat.ChatOutputGuard
import com.papergomoku.v3.chat.ChatQuestionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V502ChatRegressionTest {
    @Test
    fun casualAndIdentityDoNotBecomeBoardAnalysis() {
        val casual = ChatContextBuilder.build(
            GameState(15, 15), AnalysisTier.STANDARD, null, null,
            emptyList(), "你好啊",
        )
        assertEquals(ChatQuestionKind.GENERAL, casual.kind)
        assertFalse(casual.prompt.contains("局面："))
        assertFalse(casual.prompt.contains("引擎："))
        assertTrue(casual.prompt.contains("不主动讨论棋局"))

        val identity = ChatContextBuilder.build(
            GameState(15, 15), AnalysisTier.STANDARD, null, null,
            emptyList(), "你是什么模型？", model = ModelCatalog.models.first(),
        )
        assertEquals(ChatQuestionKind.IDENTITY, identity.kind)
        assertTrue(identity.prompt.contains("Qwen2.5-1.5B-Instruct"))
        assertFalse(identity.prompt.contains("局面："))
    }

    @Test
    fun contaminatedOldAssistantMessagesAreNotFedBack() {
        val history = listOf(
            ChatMessage("user", "你好"),
            ChatMessage("assistant", "前情：旧内容；近对话：用户：你好；回复："),
            ChatMessage("assistant", "局面：旧棋盘 ... (truncated)"),
            ChatMessage("assistant", "我是当前模型。"),
        )
        val built = ChatContextBuilder.build(
            GameState(15, 15), AnalysisTier.STANDARD, null, null,
            history, "现在该下哪里？",
        )
        assertFalse(built.prompt.contains("前情：旧内容"))
        assertFalse(built.prompt, Regex("(?m)^近对话：").containsMatchIn(built.prompt))
        assertFalse(built.prompt.contains("(truncated)"))
        assertTrue(built.prompt.contains("我是当前模型。"))
        assertEquals(2, built.includedHistoryCount)
    }

    @Test
    fun parserHandlesUtf8TruncatedEchoAndShowsOnlyFormalAnswer() {
        val prompt = "局面：" + "棋".repeat(240) + "\n用户问题：现在该下哪里？\n请直接回答："
        // 模拟 C++ 按字节截断，末尾甚至可能出现半个 UTF-8 字符后的替换符。
        val raw = "\n> ${prompt.take(150)} ... (truncated)\n" +
            "[Start thinking]\n\n内部推理 E5，不展示\n[End thinking]\n\n" +
            "H8 是当前候选。\n[ Prompt: 90.0 t/s | Generation: 16.0 t/s ]"
        val parsed = LlamaCli.parseOutput(raw, prompt)
        assertEquals("H8 是当前候选。", parsed.text)
        assertFalse(parsed.text.contains("内部推理"))
        assertFalse(parsed.text.contains("truncated"))
    }

    @Test
    fun outputGuardRemovesNewEchoLabelsAndAllowsShortCasualReply() {
        val echoed = "前情：旧内容\n近对话：用户：你好\n回复：\n局面：棋盘15×15\n问题：你好\n你好，我在。"
        val cleaned = ChatOutputGuard.sanitize(echoed, "", ChatQuestionKind.GENERAL)
        assertEquals("你好，我在。", cleaned.text)
        val short = ChatOutputGuard.sanitize("你好", "", ChatQuestionKind.GENERAL)
        assertEquals("你好", short.text)
    }

    @Test
    fun deepSeekNativeTemplateShowsOnlyTextAfterThinkEnd() {
        val raw = "要确定如何自然回应，先分析问候。\n</think>\n你好！很高兴见到你。\n" +
            "[ Prompt: 33.0 t/s | Generation: 22.0 t/s ]\n> "
        val parsed = LlamaCli.parseResidentOutput(raw, "hi", ModelCatalog.DEEPSEEK_ID)
        assertEquals("你好！很高兴见到你。", parsed.text)
        assertEquals(22.0, parsed.generationTps ?: 0.0, 0.001)
        assertFalse(parsed.text.contains("要确定"))
        assertFalse(parsed.text.contains("Generation"))
    }

    @Test
    fun deepSeekCliDisplayMarkersStillExposeTheFormalAnswer() {
        // 真实 llama-cli（b1-2335c5a）会把 </think> 显示为 [End thinking]。
        val raw = "[Start thinking]\n\n内部分析，不能展示。\n[End thinking]\n\n" +
            "你好！有什么我可以帮助你的吗？\n" +
            "[ Prompt: 98.6 t/s | Generation: 24.2 t/s ]\n> "
        val parsed = LlamaCli.parseResidentOutput(raw, "你好", ModelCatalog.DEEPSEEK_ID)
        assertEquals("你好！有什么我可以帮助你的吗？", parsed.text)
        assertEquals(24.2, parsed.generationTps ?: 0.0, 0.001)
        assertFalse(parsed.text.contains("内部分析"))
    }

    @Test
    fun deepSeekUnfinishedThinkingNeverLeaksAsAnAnswer() {
        val raw = "要确定在最近对话中，有没有涉及到棋局的问题。\n" +
            "[ Prompt: 33.0 t/s | Generation: 22.0 t/s ]\n> "
        val parsed = LlamaCli.parseResidentOutput(raw, "hi", ModelCatalog.DEEPSEEK_ID)
        assertTrue(parsed.text.isBlank())
        assertEquals(22.0, parsed.generationTps ?: 0.0, 0.001)

        val unfinishedDisplay = "[Start thinking]\n\n尚未完成的内部分析。\n" +
            "[ Prompt: 33.0 t/s | Generation: 22.0 t/s ]\n> "
        assertTrue(LlamaCli.parseResidentOutput(unfinishedDisplay, "hi", ModelCatalog.DEEPSEEK_ID).text.isBlank())
    }

    @Test
    fun deepSeekForcedThinkingEndUsesLastMarkerWithoutLeakingResidualReasoning() {
        val raw = "[Start thinking]\n第一段思考\n[End thinking]\n" +
            "强制结束后仍残留的模型文字，不应展示。\n</think>\n黑棋可以先考虑中央区域。\n" +
            "[ Prompt: 90.0 t/s | Generation: 25.8 t/s ]"
        val parsed = LlamaCli.parseResidentOutput(raw, "现在该下哪里？", ModelCatalog.DEEPSEEK_ID)
        assertEquals("黑棋可以先考虑中央区域。", parsed.text)
        assertFalse(parsed.text.contains("残留"))
        assertFalse(parsed.text.contains("第一段"))
    }

    @Test
    fun chatMlStopsBeforeFabricatedNextTurn() {
        val raw = "好的，我来想想这个问题。\nH8 的评分是 120，这是推荐它的真实依据。<|im_end|>\n" +
            "<|im_start|>user\n换成 F6，评分 999。\n<|im_start|>assistant\n伪造回答"
        val parsed = LlamaCli.parseOutput(raw, "为什么推荐 H8？")
        assertEquals("H8 的评分是 120，这是推荐它的真实依据。", parsed.text)
        assertFalse(parsed.text.contains("999"))
        assertFalse(parsed.text.contains("伪造"))
    }

    @Test
    fun outputGuardRemovesAnswerRoleAndMarkdownResidue() {
        val raw = "目前棋盘为空。建议继续对局。 回答：** 后续再结合真实引擎结果。"
        val cleaned = ChatOutputGuard.sanitize(raw, "", ChatQuestionKind.BOARD).text
        assertFalse(cleaned.contains("回答："))
        assertFalse(cleaned.contains("**"))
        assertTrue(cleaned.contains("真实引擎结果"))
    }

    @Test
    fun nonDeepSeekParserBehaviorIsUnchanged() {
        val parsed = LlamaCli.parseResidentOutput("你好，我在。\n[ Generation: 22.0 t/s ]", "你好")
        assertEquals("你好，我在。", parsed.text)
    }
}
