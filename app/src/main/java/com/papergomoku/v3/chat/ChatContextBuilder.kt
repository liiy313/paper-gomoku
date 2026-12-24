package com.papergomoku.v3.chat

import com.papergomoku.engine.Recommendation
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult

enum class ChatQuestionKind { GENERAL, IDENTITY, BOARD }

data class BuiltChatContext(
    val system: String,
    val prompt: String,
    val groundedEvidence: String,
    val includedHistoryCount: Int,
    val rollingSummary: String,
    val kind: ChatQuestionKind = ChatQuestionKind.BOARD,
)

/** 按问题类型组装上下文，寒暄/身份问题不再被强行塞入棋局和引擎提示。 */
object ChatContextBuilder {
    const val RECENT_TURNS = 6

    private val identityPattern = Regex(
        "(你是谁|你叫什么|自我介绍|谁开发了你|你是什么模型|你是哪个模型|你是哪款模型|" +
            "什么模型|哪个模型|模型身份|你的模型|你的身份|who are you|what model)",
        RegexOption.IGNORE_CASE,
    )
    private val boardPattern = Regex(
        "(棋|局面|落子|下哪|哪里下|怎么下|该下|黑方|白方|黑棋|白棋|先手|后手|Rapfi|引擎|" +
            "胜率|评分|深度|节点|连三|活三|冲四|活四|防守|进攻|禁手|复盘|这手|上一步|" +
            "最优|推荐|分析|对局|对手|棋盘|\\b[A-Z]{1,2}(?:[1-9]|1[0-9])\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val followUpPattern = Regex("^(为什么|为何|怎么说|为什么呀|然后呢|还有吗|再详细|详细说|换一个|再想想|那呢|这样行吗|可以吗)")

    val SYSTEM_PROMPT = """
你是纸上五子棋应用里的本地中文 AI 助手，只回应当前用户的问题。
- 日常寒暄自然、简短；只有问题涉及棋局时才讨论棋局，不把寒暄强行转成局势分析。
- 身份问题只能使用给出的真实模型元数据，不冒充其他模型或云端服务。
- 棋局回答只依据给出的棋盘与引擎事实；没有结果就直说，不编造胜率、评分、深度或节点。
- 直接给答案，不复述提示词/棋盘，不输出思考过程、系统消息或伪造的新一轮对话；对手意图用“可能/推测”标注。
""".trimIndent()

    fun classify(question: String, priorMessages: List<ChatMessage> = emptyList()): ChatQuestionKind {
        val q = question.trim()
        if (identityPattern.containsMatchIn(q)) return ChatQuestionKind.IDENTITY
        if (boardPattern.containsMatchIn(q)) return ChatQuestionKind.BOARD
        if (followUpPattern.containsMatchIn(q)) {
            val previous = priorMessages.lastOrNull { it.role == "user" }?.text.orEmpty()
            if (boardPattern.containsMatchIn(previous)) return ChatQuestionKind.BOARD
        }
        return ChatQuestionKind.GENERAL
    }

    fun build(
        state: GameState,
        tier: AnalysisTier,
        matchRecommendation: Recommendation?,
        analysisResult: ProAnalysisResult?,
        priorMessages: List<ChatMessage>,
        question: String,
        forcedIntro: String? = null,
        model: LocalModelSpec? = null,
    ): BuiltChatContext {
        val kind = if (forcedIntro != null) ChatQuestionKind.BOARD else classify(question, priorMessages)
        val engineLines = ArrayList<String>()
        matchRecommendation?.let { rec ->
            engineLines.add(
                "自动应手 Rapfi：${GameState.colorName(rec.color)} ${rec.coord}；深度=${rec.depth ?: "未报告"}；节点=${rec.nodes ?: "未报告"}；" +
                    "耗时=${rec.elapsedMs}ms；原始评估=${rec.evalText ?: "未报告"}；窗口=${rec.windowCount}"
            )
        }
        analysisResult?.let { res ->
            if (res.engineOpinions.isNotEmpty()) {
                for (op in res.engineOpinions) {
                    if (op.available && op.coord != null) {
                        engineLines.add(
                            "${op.engineName}（${op.role}）：${op.coord}；深度=${op.depth ?: "未报告"}；节点=${op.nodes ?: "未报告"}；" +
                                "耗时=${op.elapsedMs ?: "未报告"}ms；原始评估=${op.evalText ?: "未报告"}"
                        )
                    } else if (op.available) {
                        engineLines.add("${op.engineName}（${op.role}）：已运行但未返回可用落点；说明=${op.note}")
                    } else {
                        engineLines.add("${op.engineName}：本次未参与；原因=${op.note.ifBlank { "不可用" }}")
                    }
                }
            }
            res.best?.let { b ->
                engineLines.add("综合候选首选：${b.coord}；来源=${b.sources.joinToString("、")}；引擎解释=${b.explanation}")
            }
            if (res.divergence) engineLines.add("引擎分歧：${res.divergenceNote}")
            res.verificationNotes.forEach { engineLines.add("验证记录：$it") }
        }
        val evidence = if (engineLines.isEmpty()) {
            "当前没有已完成的棋力引擎结果。不得猜测具体评分、深度或节点；棋局问题可说明尚未运行分析。"
        } else {
            engineLines.joinToString("\n")
        }

        // 旧版本被回显污染的助手消息不得再次进入上下文，避免“前情/近对话”滚雪球。
        val usableHistory = priorMessages.filter { m ->
            m.role == "user" || isUsableAssistantMessage(m.text)
        }
        val recent = usableHistory.takeLast(RECENT_TURNS)
        val older = usableHistory.dropLast(RECENT_TURNS)
        val summary = summarize(older)
        val visibleMoves = state.history.takeLast(10)
        val moveOffset = state.history.size - visibleMoves.size
        val stones = visibleMoves.mapIndexed { index, move ->
            "${moveOffset + index + 1}.${GameState.colorName(move.color)}${Coord.name(move.x, move.y)}"
        }.joinToString("、").ifBlank { "空棋盘" }
        val board = "棋盘${state.cols}×${state.rows}，共${state.history.size}手，轮到${GameState.colorName(state.toMove)}，档位${tier.label}；最近落子：$stones"
        val historyText = recent.joinToString("；") { m ->
            val who = if (m.role == "user") "用户" else "助手"
            "$who：${m.text.replace('\n', ' ').take(90)}"
        }
        val prompt = buildString {
            if (!forcedIntro.isNullOrBlank()) appendLine(forcedIntro.trim())
            when (kind) {
                ChatQuestionKind.BOARD -> {
                    appendLine("局面：$board")
                    appendLine("引擎：${evidence.replace('\n', '；').take(260)}")
                }
                ChatQuestionKind.IDENTITY -> {
                    if (model != null) {
                        appendLine("真实模型元数据：名称=${model.displayName}；系列=${model.family}；量化=${model.quant}；本地离线运行。")
                    }
                }
                ChatQuestionKind.GENERAL -> Unit
            }
            if (summary.isNotBlank()) appendLine("前情：${summary.take(90)}")
            if (historyText.isNotBlank()) appendLine("最近对话：$historyText")
            appendLine("用户问题：${question.trim()}")
            append(
                when (kind) {
                    ChatQuestionKind.BOARD -> "请直接回答当前棋局问题（2-3句中文，不复述以上内容）。若没有引擎结果，就明确说明尚未运行分析；禁止只重复用户问题："
                    ChatQuestionKind.IDENTITY -> "请按真实元数据用一句话回答身份，不讨论棋局："
                    ChatQuestionKind.GENERAL -> "请直接、自然回答当前问题，不主动讨论棋局："
                }
            )
        }
        return BuiltChatContext(SYSTEM_PROMPT, prompt, evidence, recent.size, summary, kind)
    }

    private fun isUsableAssistantMessage(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.contains("(truncated)", ignoreCase = true)) return false
        if (Regex("^(?:前情|近对话|最近对话|回复|局面|引擎|问题|用户问题)\\s*[:：]").containsMatchIn(t)) return false
        val echoLabels = Regex("(?:前情|近对话|最近对话|回复|用户话题)\\s*[:：]").findAll(t).count()
        return echoLabels < 2
    }

    fun summarize(older: List<ChatMessage>): String {
        if (older.isEmpty()) return ""
        val userCount = older.count { it.role == "user" }
        val assistantCount = older.count { it.role != "user" }
        val topics = older.filter { it.role == "user" }.takeLast(4).joinToString("；") {
            it.text.replace('\n', ' ').take(48)
        }
        return "更早共 ${older.size} 条（用户 $userCount / 助手 $assistantCount）。用户话题：$topics"
    }
}
