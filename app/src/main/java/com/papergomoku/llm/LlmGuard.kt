package com.papergomoku.llm

/**
 * 语言模型输出的数据约束器：
 *  - 只允许出现结构化事实中提供的棋盘坐标；其它坐标替换为【未验证坐标】并记录警告；
 *  - 只允许出现胜率估算区间中给出的百分比；其它百分比替换为【未验证百分比】；
 *  - 节点/深度等指标若出现明显不在引擎真实数据里的数字，替换并警告。
 * 语言模型不能替代引擎；即使清洗通过，UI 仍把引擎数据作为主展示。
 */
object LlmGuard {
    data class Result(val text: String, val warnings: List<String>)

    private val ANSI = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
    private val COORD = Regex("""(?<![A-Za-z0-9_+\-])([A-Za-z]{1,2})([0-9]{1,2})(?![A-Za-z0-9_])""")
    private val CN_COORD = Regex("""第\s*([0-9]{1,2})\s*列\s*第?\s*([0-9]{1,2})\s*行""")
    private val PERCENT = Regex("""([0-9]{1,3}(?:\.[0-9]+)?)\s*%""")
    private val METRIC_CLAIM = Regex("""(节点数?|搜索节点|node|深度|depth|评分|得分|score)\s*(?:约|达到|为|达|:|：)?\s*([0-9][0-9,]*(?:\.[0-9]+)?)\s*([kKmM万亿]?)""")
    private val NON_COORD_WORDS = setOf("Q3", "Q4", "R1", "V1", "V2", "V3", "N1", "B1", "B2", "K1", "K2")

    fun cleanForDisplay(raw: String): String {
        var t = ANSI.replace(raw, "")
        t = t.replace(Regex("""<think>[\s\S]*?</think>"""), "")
        t = t.replace(Regex("""\[Start thinking\][\s\S]*?\[End thinking\]"""), "")
        t = t.replace(Regex("""\[Start thinking\][\s\S]*$"""), "")
        t = t.replace(Regex("""<\|[^|>]{1,40}\|>"""), "")
        t = t.replace(Regex("""<｜[^｜>]{1,40}｜>"""), "")
        t = t.replace(Regex("""(?:\s{2,}|\n)\s*(?:user|assistant|system)\b[\s\S]*$""", RegexOption.IGNORE_CASE), "")
        t = t.replace("\r\n", "\n").replace('\r', '\n')
        return t.trim()
    }

    fun sanitize(
        raw: String,
        allowedCoords: Set<String>,
        allowedPercents: Set<Int>,
        allowedMetricValues: Set<String> = emptySet()
    ): Result {
        val warnings = LinkedHashSet<String>()
        var text = cleanForDisplay(raw)
        val normalizedCoords = allowedCoords.map { it.uppercase() }.toSet()
        val invalidCoords = LinkedHashSet<String>()
        text = COORD.replace(text) { m ->
            val token = (m.groupValues[1] + m.groupValues[2]).uppercase()
            val col = m.groupValues[1].uppercase()
            val row = m.groupValues[2].toIntOrNull() ?: 99
            if (token in NON_COORD_WORDS || row !in 1..40 || col.length > 2) {
                m.value
            } else if (token in normalizedCoords) {
                token
            } else {
                invalidCoords.add(token)
                "【未验证坐标】"
            }
        }
        text = CN_COORD.replace(text) { m ->
            val col = m.groupValues[1].toIntOrNull() ?: 0
            val row = m.groupValues[2].toIntOrNull() ?: 0
            if (col !in 1..40 || row !in 1..40) {
                invalidCoords.add(m.value)
                "【未验证坐标】"
            } else {
                var n = col
                val letters = StringBuilder()
                while (n > 0) {
                    val r = (n - 1) % 26
                    letters.insert(0, ('A'.code + r).toChar())
                    n = (n - 1) / 26
                }
                val token = "$letters$row"
                if (token in normalizedCoords) token else {
                    invalidCoords.add(m.value)
                    "【未验证坐标】"
                }
            }
        }
        if (invalidCoords.isNotEmpty()) {
            warnings.add("已过滤未在结构化数据中出现的坐标：${invalidCoords.joinToString("、")}")
        }
        val invalidPercents = LinkedHashSet<String>()
        text = PERCENT.replace(text) { m ->
            val num = m.groupValues[1].toDoubleOrNull()
            val intVal = num?.toInt()
            if (intVal != null && num == intVal.toDouble() && intVal in allowedPercents) {
                m.value
            } else {
                invalidPercents.add(m.value.trim())
                "【未验证百分比】"
            }
        }
        if (invalidPercents.isNotEmpty()) {
            warnings.add("已过滤没有校准依据的百分比：${invalidPercents.joinToString("、")}")
        }
        if (allowedMetricValues.isNotEmpty()) {
            val invalidMetrics = LinkedHashSet<String>()
            text = METRIC_CLAIM.replace(text) { m ->
                val rawNum = m.groupValues[2].replace(",", "")
                val suffix = m.groupValues[3].lowercase()
                val base = rawNum.toDoubleOrNull()
                val value = when (suffix) {
                    "k" -> base?.times(1000)?.toLong()?.toString()
                    "m" -> base?.times(1_000_000)?.toLong()?.toString()
                    "万" -> base?.times(10_000)?.toLong()?.toString()
                    "亿" -> base?.times(100_000_000)?.toLong()?.toString()
                    else -> rawNum.substringBefore(".")
                }
                if (value != null && allowedMetricValues.contains(value)) m.value else {
                    invalidMetrics.add(m.value)
                    "${m.groupValues[1]}【未验证数值】"
                }
            }
            if (invalidMetrics.isNotEmpty()) {
                warnings.add("已过滤与引擎真实输出不符的指标：${invalidMetrics.joinToString("、")}")
            }
        }
        return Result(text.trim(), warnings.toList())
    }
}