package com.papergomoku.v3.chat

/** 只保留当前模型的正式回答；提示词回显、思考过程和伪造角色文本不进入界面或后续历史。 */
object ChatOutputGuard {
    private val sentenceSplit = Regex("(?<=[。！？!?\\n])")
    private val winRateWord = Regex("胜率|获胜概率|赢面|胜负概率|获胜几率|胜算")
    private val scoreOrMetricWord = Regex("评估分|评分|分值|目数|centipawn|score|深度|节点", RegexOption.IGNORE_CASE)
    private val numberRegex = Regex("[-+]?\\d+(?:\\.\\d+)?")
    private val thinkBlock = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val unclosedThinkBlock = Regex("<think>[\\s\\S]*$", RegexOption.IGNORE_CASE)
    private val thinkTag = Regex("</?think>", RegexOption.IGNORE_CASE)
    private val fakeSystemLine = Regex(
        """(?m)^\s*(?:系统|system|系统消息|管理员)\s*[:：].*$""",
        RegexOption.IGNORE_CASE,
    )
    private val dialogueRolePrefix = Regex(
        """(?m)^\s*(?:assistant|助手|user|用户)\s*[:：]\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val refocusLine = Regex(
        """(?m)^\s*建议(?:用户)?先运行(?:一下)?分析[^\n]*$""",
        RegexOption.IGNORE_CASE,
    )
    private val echoLine = Regex(
        """(?m)^\s*(?:前情|近对话|最近对话|用户话题|局面|引擎|问题|用户问题|真实模型元数据|【[^】]+】)\s*[:：]?.*$"""
    )
    private val echoLineMarkers = listOf(
        "【真实棋盘】", "【本轮可追溯引擎结果】", "【较早对话滚动摘要】",
        "【最近 ", "【用户本轮问题】", "（无更早对话）", "（无历史对话",
        "请直接回答", "请按真实元数据", "请用 2-3 句简单中文说明", "这是轮到你主动点评的时刻",
    )

    data class Result(val text: String, val removedSentences: Int)

    private fun stripPromptEchoAndRoleplay(raw: String): String {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        text = thinkBlock.replace(text, "")
        text = unclosedThinkBlock.replace(text, "")
        text = thinkTag.replace(text, "")
        val marker = "【用户本轮问题】"
        val markerIdx = text.lastIndexOf(marker)
        if (markerIdx >= 0) {
            text = text.substring(markerIdx + marker.length).trimStart('\n', ' ', '\t')
        }
        text = fakeSystemLine.replace(text, "")
        text = refocusLine.replace(text, "")
        text = dialogueRolePrefix.replace(text, "")
        text = echoLine.replace(text, "")
        text = text.replace(Regex("""(?m)^\s*(?:回复|答案|回答)\s*[:：]\s*"""), "")
        val keptLines = text.lines().filterNot { line ->
            val t = line.trim()
            if (t.isEmpty()) return@filterNot false
            echoLineMarkers.any { t.startsWith(it) } ||
                t.contains("... (truncated)") ||
                (t.startsWith("棋盘") && t.contains("当前轮次=")) ||
                (t.startsWith("棋盘") && t.contains("最近落子：") && t.contains("轮到")) ||
                t.startsWith("自动应手 Rapfi：") ||
                t.startsWith("综合候选首选：") ||
                t.startsWith("局面：") ||
                t.startsWith("引擎：") ||
                t.startsWith("前情：") ||
                t.startsWith("近对话：") ||
                t.startsWith("最近对话：") ||
                t.startsWith("问题：") ||
                t.startsWith("用户问题：")
        }
        text = keptLines.joinToString("\n").trim()
        text = text.replace(Regex("""建议(?:用户)?先运行(?:一下)?分析[。.!！]?"""), "")
        return text.trim()
    }

    fun sanitize(
        raw: String,
        groundedEvidence: String,
        kind: ChatQuestionKind = ChatQuestionKind.BOARD,
    ): Result {
        if (raw.isBlank()) return Result("", 0)
        val evidence = groundedEvidence.lowercase()
        val cleaned = stripPromptEchoAndRoleplay(raw)
        var removed = 0
        val kept = ArrayList<String>()
        val seen = HashSet<String>()
        for (rawSentence in cleaned.split(sentenceSplit)) {
            val sentence = rawSentence.trim().trimStart('-', '•', '*', ' ').trim()
                .replace(Regex("""^(?:回复|答案|回答)\s*[:：]\s*"""), "")
                .replace("**", "")
                .replace("__", "")
                .trim()
            if (sentence.isEmpty()) continue
            if (kind == ChatQuestionKind.BOARD && sentence.length <= 2) continue
            if (kind == ChatQuestionKind.BOARD && winRateWord.containsMatchIn(sentence)) {
                removed++
                continue
            }
            if (kind == ChatQuestionKind.BOARD && scoreOrMetricWord.containsMatchIn(sentence)) {
                val numbers = numberRegex.findAll(sentence).map { it.value }.toList()
                if (numbers.isEmpty() || numbers.any { it.lowercase() !in evidence }) {
                    removed++
                    continue
                }
            }
            val normalized = sentence.replace(Regex("[\\s，。,.!！？?、]"), "")
            if (normalized.isNotEmpty() && !seen.add(normalized)) {
                removed++
                continue
            }
            kept.add(sentence)
            if (kept.size >= 4) break
        }
        var joined = kept.joinToString(if (cleaned.contains('\n')) "\n" else "") { it }
            .replace(Regex("[ \\t]{2,}"), " ")
            .trim()
        if (joined.length > 260) {
            joined = joined.take(260).trimEnd('，', ',', '、', ' ', '\n') + "…"
        }
        return Result(
            text = if (joined.isBlank()) {
                if (removed > 0 && kind == ChatQuestionKind.BOARD) {
                    "（模型回复中的重复、思考过程或未经引擎验证的内容已隐藏，请以引擎原始数据为准。）"
                } else ""
            } else joined,
            removedSentences = removed,
        )
    }
}
