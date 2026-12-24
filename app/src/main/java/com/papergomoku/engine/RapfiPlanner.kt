package com.papergomoku.engine

import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class EngineException(message: String) : Exception(message)

data class Recommendation(
    val x: Int,
    val y: Int,
    val color: Int,
    val strength: Strength,
    val elapsedMs: Long,
    val evalText: String?,
    val windowCount: Int,
    val tiled: Boolean,
    val evalScore: Double? = null,
    val depth: Int? = null,
    val nodes: Long? = null,
    val speed: Long? = null,
    val rawInfo: List<String> = emptyList()
) {
    val coord: String get() = Coord.name(x, y)

    fun modeDescription(): String = if (tiled) {
        "分段适配（$windowCount 个局部窗口）"
    } else {
        "Rapfi 整盘精确分析"
    }
}

data class EngineMetrics(
    val evalScore: Double? = null,
    val evalText: String? = null,
    val depth: Int? = null,
    val nodes: Long? = null,
    val speed: Long? = null,
    val timeMs: Long? = null
)

/** Rapfi 实际承载棋盘中的一个矩形窗口，坐标为整张实际棋盘的坐标（从 0 起）。 */
data class AnalysisWindow(
    val x0: Int,
    val y0: Int,
    val width: Int,
    val height: Int
) {
    val x1: Int get() = x0 + width - 1
    val y1: Int get() = y0 + height - 1

    fun contains(x: Int, y: Int): Boolean = x in x0..x1 && y in y0..y1
}

data class WindowResult(
    val window: AnalysisWindow,
    val localX: Int,
    val localY: Int,
    val evalScore: Double?,
    val evalText: String?,
    val depth: Int? = null,
    val nodes: Long? = null,
    val speed: Long? = null,
    val rawInfo: List<String> = emptyList()
) {
    val globalX: Int get() = window.x0 + localX
    val globalY: Int get() = window.y0 + localY
}

/**
 * Rapfi 棋盘尺寸适配的全部纯逻辑，便于本地单元测试。
 *
 * 事实依据（Rapfi 0.44.01 源码）：
 *  - `START N` 仅接受 5..22 的正方形棋盘（pos.h: MAX_BOARD_SIZE = 32 - 2*5 = 22）；
 *  - `RECTSTART x,y` 直接返回 "Rectangular board is not supported."。
 *
 * 因此：
 *  1. 实际棋盘两边都 <= 22 时，用 N=max(列, 行) 的正方形棋盘承载，只使用左上角
 *     实际 列×行 区域，其余填充格用 YXBLOCK 全部封禁，坐标原样传递不做翻转；
 *  2. 任一边 > 22 时，切成最多 4 个 22×22 重叠窗口（重叠 4 行/列，任意五连都完整
 *     落在至少一个窗口内），逐个调用 Rapfi，把局部落点按窗口偏移还原并聚合成一个
 *     实际棋盘内的落点。该模式为分段近似，界面与报告都会明确标注。
 */
object RapfiPlanner {
    const val MAX_ENGINE_SIDE = 22

    fun buildWindows(cols: Int, rows: Int, stones: List<Move>): List<AnalysisWindow> {
        if (cols <= MAX_ENGINE_SIDE && rows <= MAX_ENGINE_SIDE) {
            return listOf(AnalysisWindow(0, 0, cols, rows))
        }

        if (stones.isEmpty()) {
            val w = min(MAX_ENGINE_SIDE, cols)
            val h = min(MAX_ENGINE_SIDE, rows)
            return listOf(AnalysisWindow((cols - w) / 2, (rows - h) / 2, w, h))
        }

        fun ranges(total: Int): List<Pair<Int, Int>> = if (total <= MAX_ENGINE_SIDE) {
            listOf(0 to total)
        } else {
            listOf(0 to MAX_ENGINE_SIDE, total - MAX_ENGINE_SIDE to total)
        }

        val xRanges = ranges(cols)
        val yRanges = ranges(rows)
        val windows = ArrayList<AnalysisWindow>()
        for ((x0, x1) in xRanges) {
            for ((y0, y1) in yRanges) {
                windows.add(AnalysisWindow(x0, y0, x1 - x0, y1 - y0))
            }
        }
        return windows.filter { w -> stones.any { w.contains(it.x, it.y) } }
            .ifEmpty { listOf(AnalysisWindow(0, 0, min(MAX_ENGINE_SIDE, cols), min(MAX_ENGINE_SIDE, rows))) }
    }

    fun carrierSize(window: AnalysisWindow): Int = max(window.width, window.height)

    /**
     * 返回需要封禁的填充格（局部坐标）。只有正方形承载棋盘会比实际窗口多出格子时才有内容。
     */
    fun paddingTokens(window: AnalysisWindow): List<String> {
        val carrier = carrierSize(window)
        val result = ArrayList<String>()
        for (y in 0 until carrier) {
            for (x in 0 until carrier) {
                if (x >= window.width || y >= window.height) {
                    result.add("$x,$y")
                }
            }
        }
        return result
    }

    /**
     * 将整盘棋子筛选并平移到窗口内，保留原有先后顺序。
     *
     * Rapfi 的 BOARD 协议中 1=SELF、2=OPPO 是相对「先手棋子的颜色」而言的（不是固定的黑/白），
     * 引擎最终轮到哪一方走由最后一手决定。因此这里：
     *  - 以窗口内第一颗棋子的颜色作为 SELF（flag=1），另一色为 OPPO（flag=2）；
     *  - 若依次摆完后轮到的一方不是 `analyzingColor`，追加一行 PASS（-1,-1,flag）翻转行棋方；
     *  - 空盘时默认轮到黑棋，若要分析白棋则发送一条 OPPO 的 PASS 让引擎从白方开始搜索。
     * 已用真实 Rapfi 0.44.01 验证：四颗同色棋子 + PASS 后引擎按该方行棋并返回正确的取胜点。
     */
    fun windowBoardTokens(window: AnalysisWindow, stones: List<Move>, analyzingColor: Int): List<String> {
        val inWindow = stones.filter { window.contains(it.x, it.y) }
        if (inWindow.isEmpty()) {
            return if (analyzingColor == GameState.WHITE) listOf("-1,-1,2") else emptyList()
        }
        val firstColor = inWindow.first().color
        val tokens = ArrayList<String>(inWindow.size + 1)
        for (m in inWindow) {
            val flag = if (m.color == firstColor) 1 else 2
            tokens.add("${m.x - window.x0},${m.y - window.y0},$flag")
        }
        val sideToMove = GameState.opponent(inWindow.last().color)
        if (sideToMove != analyzingColor) {
            val passFlag = if (sideToMove == firstColor) 1 else 2
            tokens.add("-1,-1,$passFlag")
        }
        return tokens
    }

    /** 解析 Rapfi 的 MESSAGE 行中的全部真实指标（Eval / Depth / Node / Speed / Time）。 */
    fun parseMetrics(messages: List<String>): EngineMetrics? {
        var evalScore: Double? = null
        var evalText: String? = null
        var depth: Int? = null
        var nodes: Long? = null
        var speed: Long? = null
        var timeMs: Long? = null
        val evalRegex = Regex("""Eval\s+([+-]?M?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        val depthRegex = Regex("""Depth\s+(\d+)(?:\s*-\s*(\d+))?""", RegexOption.IGNORE_CASE)
        val nodeRegex = Regex("""Node\s+(\d+)""", RegexOption.IGNORE_CASE)
        val speedRegex = Regex("""Speed\s+([0-9.]+)\s*([KMG]?)""", RegexOption.IGNORE_CASE)
        val timeRegex = Regex("""Time\s+(\d+)\s*ms""", RegexOption.IGNORE_CASE)
        for (line in messages) {
            if (!line.contains("MESSAGE", ignoreCase = true) && !line.contains("Depth", ignoreCase = true)) continue
            evalRegex.find(line)?.let {
                evalText = it.groupValues[1]
                evalScore = parseEvalValue(it.groupValues[1])
            }
            depthRegex.find(line)?.let {
                val second = it.groupValues.getOrNull(2)?.toIntOrNull()
                depth = second ?: it.groupValues[1].toIntOrNull()
            }
            nodeRegex.find(line)?.let { nodes = it.groupValues[1].toLongOrNull() }
            speedRegex.find(line)?.let {
                val base = it.groupValues[1].toDoubleOrNull() ?: 0.0
                val mult = when (it.groupValues[2].uppercase()) {
                    "K" -> 1_000.0; "M" -> 1_000_000.0; "G" -> 1_000_000_000.0; else -> 1.0
                }
                speed = (base * mult).toLong()
            }
            timeRegex.find(line)?.let { timeMs = it.groupValues[1].toLongOrNull() }
        }
        if (listOf(evalScore, depth, nodes, speed, timeMs).all { it == null }) return null
        return EngineMetrics(evalScore, evalText, depth, nodes, speed, timeMs)
    }

    fun parseEval(messages: List<String>): Pair<Double, String?>? {
        val metrics = parseMetrics(messages) ?: return null
        val score = metrics.evalScore ?: return null
        return score to (metrics.evalText ?: "")
    }

    fun parseEvalValue(raw: String): Double {
        val upper = raw.uppercase()
        val sign = when {
            upper.startsWith("-") -> -1.0
            else -> 1.0
        }
        val body = upper.removePrefix("+").removePrefix("-")
        return if (body.startsWith("M")) {
            val steps = body.substring(1).toDoubleOrNull() ?: 0.0
            sign * (1_000_000.0 - steps * 1000.0)
        } else {
            sign * (body.toDoubleOrNull() ?: 0.0)
        }
    }

    /** 从多个局部窗口结果中选出最终落点；任何越界或已占用坐标都会被丢弃。 */
    fun chooseBest(
        results: List<WindowResult>,
        cols: Int,
        rows: Int,
        occupied: Set<Long>
    ): WindowResult? {
        val valid = results.filter {
            it.globalX in 0 until cols &&
                it.globalY in 0 until rows &&
                !occupied.contains(key(it.globalX, it.globalY))
        }
        if (valid.isEmpty()) return null

        val votes = valid.groupingBy { key(it.globalX, it.globalY) }.eachCount()
        val centerX = (cols - 1) / 2.0
        val centerY = (rows - 1) / 2.0

        return valid.maxWithOrNull(
            compareBy<WindowResult> { result ->
                val count = votes[key(result.globalX, result.globalY)] ?: 1
                (result.evalScore ?: 0.0) + (count - 1) * 30.0
            }.thenBy { result ->
                // 数值相同（或都没有评价值）时，更靠近实际棋盘中心者优先。
                -(abs(result.globalX - centerX) + abs(result.globalY - centerY))
            }
        )
    }

    fun occupiedKeys(stones: List<Move>): Set<Long> = stones.map { key(it.x, it.y) }.toSet()

    fun key(x: Int, y: Int): Long = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)

    fun describeMode(cols: Int, rows: Int): String {
        return if (cols <= MAX_ENGINE_SIDE && rows <= MAX_ENGINE_SIDE) {
            "整盘精确分析（Rapfi ${max(cols, rows)}×${max(cols, rows)} 承载棋盘，仅实际区域可落子）"
        } else {
            "分段适配（最多 4 个 ${MAX_ENGINE_SIDE}×${MAX_ENGINE_SIDE} 重叠局部窗口）"
        }
    }
}