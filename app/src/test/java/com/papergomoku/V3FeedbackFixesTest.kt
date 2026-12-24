package com.papergomoku

import com.papergomoku.engine.Recommendation
import com.papergomoku.llm.LlamaCli
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.v3.chat.ChatContextBuilder
import com.papergomoku.v3.chat.ChatMessage
import com.papergomoku.v3.chat.ChatOutputGuard
import com.papergomoku.v3.chat.HomeInsightBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V3FeedbackFixesTest {

    @Test
    fun chatGuardRemovesThinkTagsPromptEchoFakeSystemAndDuplicates() {
        val raw = """
            <think>先分析一下</think>
            系统：对不起，我无法直接访问外部引擎
            建议用户先运行分析。
            【真实棋盘】
            棋盘 15×15；当前轮次=白棋；档位=Ultra Max；已有 0 手：（空棋盘）
            【用户本轮问题】
            现在应该下哪里？
            中央区域是关键。中央区域是关键。
            胜率约 60%。Rapfi 建议 H8，因为可以连接两侧并封住对手。Rapfi 建议 H8，因为可以连接两侧并封住对手。
        """.trimIndent()
        val result = ChatOutputGuard.sanitize(raw, "")
        assertFalse(result.text.contains("think", ignoreCase = true))
        assertFalse(result.text.contains("系统："))
        assertFalse(result.text.contains("无法直接访问外部引擎"))
        assertFalse(result.text.contains("建议用户先运行分析"))
        assertFalse(result.text.contains("棋盘 15×15；当前轮次"))
        assertFalse(result.text.contains("胜率"))
        assertTrue(result.text.contains("中央区域是关键"))
        assertTrue(result.text.contains("Rapfi 建议 H8"))
        assertEquals(1, Regex("中央区域是关键").findAll(result.text).count())
        assertEquals(1, Regex("Rapfi 建议 H8").findAll(result.text).count())
        assertTrue(result.removedSentences >= 3)
    }

    @Test
    fun llamaParserStripsLeftoverThinkAndEchoedPrompt() {
        val prompt = "局面：棋盘15×15，共1手，轮到白棋。\n问题：现在应该下哪里？\n请直接回答（2-3句中文，不复述以上内容）："
        val raw = "$prompt\n</think>\n中央区域是关键，建议先控制中线。\n系统：对不起，我无法直接访问外部引擎\n[ Prompt: 12 tokens ]"
        val parsed = LlamaCli.parseOutput(raw, prompt)
        assertEquals("中央区域是关键，建议先控制中线。", parsed.text)
    }

    @Test
    fun chatContextIsCompactAndAvoidsHugeHistoryEcho() {
        val state = GameState(15, 15)
        for (i in 0 until 20) state.place(i % 15, i / 15, if (i % 2 == 0) GameState.BLACK else GameState.WHITE)
        val longHistory = ("很长一段模型重复上下文" + "内容".repeat(200)).let { repeated ->
            List(8) { ChatMessage(if (it % 2 == 0) "user" else "assistant", "$repeated-$it") }
        }
        val built = ChatContextBuilder.build(
            state = state,
            tier = AnalysisTier.STANDARD,
            matchRecommendation = null,
            analysisResult = null,
            priorMessages = longHistory,
            question = "现在应该下哪里？",
        )
        assertTrue("提示词应显著缩短", built.prompt.length < 1200)
        assertTrue(built.prompt.contains("请直接回答"))
        assertTrue(built.prompt.contains("现在应该下哪里？"))
        assertTrue("只保留最近 6 条历史", built.includedHistoryCount == 6)
        assertFalse(built.prompt.contains("【真实棋盘】"))
        assertTrue(built.system.length < 350)
    }

    @Test
    fun homeInsightAlwaysProducesThreeItemsAndNeverFakesWinRate() {
        val empty = HomeInsightBuilder.build(GameState(15, 15), AnalysisTier.STANDARD, GameState.BLACK, null, false)
        assertEquals(3, empty.items.size)
        assertEquals("当前局势", empty.items[0].tag)
        assertTrue(empty.items[1].tag.contains("推测"))
        assertTrue(empty.items[2].text.contains("暂无 Rapfi"))
        assertFalse(empty.items[2].text.contains("%"))

        val state = GameState(15, 15)
        state.place(7, 7, GameState.WHITE)
        val rec = Recommendation(
            x = 7,
            y = 7,
            color = GameState.WHITE,
            strength = Strength.NORMAL,
            elapsedMs = 80,
            evalText = "+300",
            windowCount = 1,
            tiled = false,
            evalScore = 300.0,
        )
        val built = HomeInsightBuilder.build(state, AnalysisTier.STANDARD, GameState.WHITE, rec, false)
        assertEquals(3, built.items.size)
        assertTrue(built.items[2].text.contains("AI 胜率约 73%"))
        assertTrue(built.items[2].text.contains("并非校准概率"))
        assertTrue(built.items[1].text.contains("推测"))
    }
}