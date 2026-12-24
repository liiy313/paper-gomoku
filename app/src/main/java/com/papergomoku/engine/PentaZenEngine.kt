package com.papergomoku.engine

import com.papergomoku.llm.LocalInferenceCoordinator

import android.content.Context
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * PentaZen 0.4.18 独立验证引擎封装（Gomocup 协议，真实独立 C++ 搜索/评估实现）。
 *
 * 已核实的兼容边界（源码 + x64 实测）：
 *  - 每个独立二进制只支持一个正方形尺寸（本项目实际内置并验证的是 15×15）；START 其他数字、RECTSTART 均返回 ERROR；
 *  - BOARD 协议忽略颜色标记，按落子顺序严格黑白交替，因此只支持「标准交替局面」且轮到分析方行棋：
 *      分析黑方要求 黑子数 == 白子数；分析白方要求 黑子数 == 白子数 + 1；
 *    不满足时明确返回不兼容，不改变真实棋盘位置关系强行套用；
 *  - 非 15×15 正方形或非标准交替局面由编排器跳过，并记录原因。
 */
class PentaZenEngine(
    private val context: Context,
    val boardSide: Int = 15,
    private val binaryOverride: File? = null,
    private val workDirOverride: File? = null
) : GomokuEngine {

    init {
        require(boardSide == 15 || boardSide == 20) { "PentaZen 仅支持 15 或 20" }
    }

    private val binary: File
        get() = binaryOverride ?: File(context.applicationInfo.nativeLibraryDir, "libpentazen$boardSide.so")

    private val workDir: File
        get() = workDirOverride ?: context.filesDir

    fun compatibility(cols: Int, rows: Int, stones: List<Move>, analyzingColor: Int): Pair<Boolean, String> {
        if (cols != boardSide || rows != boardSide) {
            return false to "仅支持 ${boardSide}×${boardSide} 正方形（当前 ${cols}×${rows}）"
        }
        val black = stones.count { it.color == GameState.BLACK }
        val white = stones.count { it.color == GameState.WHITE }
        val legal = if (analyzingColor == GameState.BLACK) black == white else black == white + 1
        if (!legal) {
            return false to "仅支持标准交替局面且轮到分析方行棋（当前 黑$black/白$white，分析${GameState.colorName(analyzingColor)}）"
        }
        return true to "15 路标准交替局面兼容"
    }

    override suspend fun analyze(
        request: AnalysisRequest,
        onProgress: (completed: Int, total: Int) -> Unit
    ): Recommendation {
        LocalInferenceCoordinator.beginEngineTask()
        try {
            return withContext(Dispatchers.IO) {
        val (ok, reason) = compatibility(request.cols, request.rows, request.stones, request.analyzingColor)
        if (!ok) throw EngineException("PentaZen 不适用：$reason")
        val exe = binary
        if (!exe.isFile) throw EngineException("PentaZen 引擎组件缺失（libpentazen$boardSide.so），请重新安装 APK")
        if (!exe.canExecute() && !exe.setExecutable(true)) throw EngineException("无法执行 PentaZen 引擎组件")

        val budget = request.timeBudgetMs ?: request.strength.timeMs
        val timeMs = budget.coerceIn(150L, 300_000L)
        val tokens = alternatingTokens(request.stones)
        val ctx = coroutineContext
        val startedAt = System.nanoTime()
        val process = NativeLineProcess(exe, workDir, "pentazen$boardSide")
        try {
            process.send("START $boardSide")
            val startLine = process.readUntil(15_000L, { !ctx.isActive }) {
                it.trim().equals("OK", true) || it.startsWith("ERROR", true)
            }.first
            if (!startLine.trim().equals("OK", true)) throw EngineException("PentaZen 初始化失败：$startLine")
            process.send("INFO rule 0")
            process.send("INFO timeout_turn $timeMs")
            val boardLines = ArrayList<String>(tokens.size + 2)
            boardLines.add("BOARD")
            boardLines.addAll(tokens)
            boardLines.add("DONE")
            process.sendBatch(boardLines)
            onProgress(0, 1)
            val read = process.readUntil(timeMs + 15_000L, { !ctx.isActive }) { line ->
                val t = line.trim()
                t.startsWith("ERROR", true) || MOVE_REGEX.matches(t)
            }
            val resultLine = read.first.trim()
            if (resultLine.startsWith("ERROR", true)) throw EngineException("PentaZen 计算失败：$resultLine")
            val match = MOVE_REGEX.matchEntire(resultLine) ?: throw EngineException("PentaZen 返回无法识别：$resultLine")
            val x = match.groupValues[1].toInt()
            val y = match.groupValues[2].toInt()
            if (x !in 0 until request.cols || y !in 0 until request.rows) {
                throw EngineException("PentaZen 返回越界坐标（$x,$y），已拒绝")
            }
            if (request.banned.any { it.first == x && it.second == y }) {
                throw EngineException("PentaZen 返回被封锁候选点（$x,$y），已拒绝")
            }
            if (request.stones.any { it.x == x && it.y == y }) {
                throw EngineException("PentaZen 返回已占用点（$x,$y），已拒绝")
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            val infoLines = read.second.filter { it.startsWith("MESSAGE") && it.contains(" dep ") }
            val metrics = infoLines.mapNotNull { parseInfoLine(it) }.lastOrNull()
            onProgress(1, 1)
            Recommendation(
                x = x,
                y = y,
                color = request.analyzingColor,
                strength = request.strength,
                elapsedMs = elapsedMs,
                evalText = metrics?.evalText,
                windowCount = 1,
                tiled = false,
                evalScore = metrics?.score,
                depth = metrics?.depth,
                nodes = metrics?.nodes,
                speed = metrics?.speed,
                rawInfo = infoLines
            )
        } finally {
            process.close()
        }
            }
        } finally {
            LocalInferenceCoordinator.endEngineTask()
        }
    }

    /**
     * 将标准交替局面重建为「黑、白、黑、白…」序列。
     * 只改变落子记录顺序，不改变任何棋子的位置/颜色；PentaZen 只依赖棋盘与下一手方。
     */
    private fun alternatingTokens(stones: List<Move>): List<String> {
        val blacks = stones.filter { it.color == GameState.BLACK }
        val whites = stones.filter { it.color == GameState.WHITE }
        val tokens = ArrayList<String>(stones.size)
        for (i in blacks.indices) {
            tokens.add("${blacks[i].x},${blacks[i].y},1")
            if (i < whites.size) tokens.add("${whites[i].x},${whites[i].y},2")
        }
        return tokens
    }

    data class PentaMetrics(
        val score: Double?,
        val evalText: String?,
        val depth: Int?,
        val nodes: Long?,
        val speed: Long?,
        val timeMs: Long?
    )

    companion object {
        const val ENGINE_NAME = "PentaZen"
        const val ENGINE_VERSION = "0.4.18"
        private val MOVE_REGEX = Regex("""^\s*(\d+)\s*,\s*(\d+)\s*$""")
        private val EVAL_REGEX = Regex("""\bev\s+([+-]?(?:v)?\d+)""")
        private val NODE_REGEX = Regex("""\bnd\s+([0-9]+(?:\.[0-9]+)?)\s*([kmgtKMG T]?)""")
        private val TIME_REGEX = Regex("""\btm\s+(\d+)""")
        private val SPEED_REGEX = Regex("""\bsp\s+(\d+)""")

        /**
         * 解析 `MESSAGE dep <raw>-<raw> ev +v1 nd 889k tm 703 sp 1265`。
         * PentaZen 把深度 int8 直接当字符输出，所以 ISO-8859-1 字符码本身就是深度值。
         */
        fun parseInfoLine(line: String): PentaMetrics? {
            if (!line.contains(" dep ")) return null
            val depStart = line.indexOf(" dep ") + 5
            val evIdx = line.indexOf(" ev ", depStart)
            val depRaw = if (evIdx > depStart) line.substring(depStart, evIdx).trim() else ""
            val depth = parseDepthRaw(depRaw)
            val evalText = EVAL_REGEX.find(line)?.groupValues?.get(1)
            val score = evalText?.let { parseScore(it) }
            val nodeMatch = Regex("""\bnd\s+(\d+)\s*([kmgtKMG]?)""").find(line)
            val nodes = nodeMatch?.let {
                val base = it.groupValues[1].toDoubleOrNull() ?: 0.0
                val mult = when (it.groupValues[2].lowercase(Locale.US)) {
                    "k" -> 1_000.0; "m" -> 1_000_000.0; "g" -> 1_000_000_000.0; "t" -> 1_000_000_000_000.0; else -> 1.0
                }
                (base * mult).toLong()
            }
            val speed = SPEED_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull()
            val timeMs = TIME_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull()
            return PentaMetrics(score, evalText, depth, nodes, speed, timeMs)
        }

        private fun parseDepthRaw(raw: String): Int? {
            if (raw.isBlank()) return null
            val parts = raw.split("-")
            val values = parts.mapNotNull { p ->
                if (p.isEmpty()) return@mapNotNull null
                val first = p[0].code
                val n = if (first < 32 || (first in 128..159)) first else p.toIntOrNull()
                n?.takeIf { it in 0..200 }
            }
            return values.maxOrNull()
        }

        fun parseScore(token: String): Double? {
            val t = token.trim()
            if (t.isEmpty()) return null
            val sign = if (t.startsWith("-")) -1.0 else 1.0
            val body = t.removePrefix("+").removePrefix("-")
            if (body.startsWith("v", ignoreCase = true)) {
                val k = body.substring(1).toDoubleOrNull() ?: return null
                return sign * (1_000_000.0 - k * 1000.0)
            }
            return sign * (body.toDoubleOrNull() ?: return null)
        }
    }
}