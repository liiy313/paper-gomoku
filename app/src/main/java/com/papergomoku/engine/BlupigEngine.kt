package com.papergomoku.engine

import com.papergomoku.llm.LocalInferenceCoordinator

import android.content.Context
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * blupig-gomoku 独立补充分析引擎（Gomocup 协议，C++11 独立 alpha-beta/威胁搜索实现）。
 *
 * 已核实兼容边界（源码 + x64 实测）：
 *  - START 仅接受 15..20 的正方形棋盘，其他尺寸返回 ERROR；不支持矩形/RECTSTART；
 *  - BOARD 可接受任意颜色分布：内部固定把 flag=1 当作 AI 方、flag=2 当作对手，
 *    因此可以把用户指定的分析方映射为 1，另一色映射为 2，不要求黑白交替；
 *  - 空盘时 BOARD 返回 -1,-1，这里改用协议 BEGIN 获取引擎固定天元应手；
 *  - INFO timeout_turn 会被引擎内部额外加 500ms，这里传入预算减去 500ms 以贴近预算。
 */
class BlupigEngine(
    private val context: Context,
    private val binaryOverride: File? = null,
    private val workDirOverride: File? = null
) : GomokuEngine {

    private val binary: File
        get() = binaryOverride ?: File(context.applicationInfo.nativeLibraryDir, "libblupig.so")

    private val workDir: File
        get() = workDirOverride ?: context.filesDir

    fun compatibility(cols: Int, rows: Int): Pair<Boolean, String> {
        if (cols != rows || cols !in 15..20) {
            return false to "仅支持 15–20 的正方形棋盘（当前 ${cols}×${rows}）"
        }
        return true to "15–20 路正方形兼容"
    }

    override suspend fun analyze(
        request: AnalysisRequest,
        onProgress: (completed: Int, total: Int) -> Unit
    ): Recommendation {
        LocalInferenceCoordinator.beginEngineTask()
        try {
            return withContext(Dispatchers.IO) {
        val (ok, reason) = compatibility(request.cols, request.rows)
        if (!ok) throw EngineException("blupig 不适用：$reason")
        val exe = binary
        if (!exe.isFile) throw EngineException("blupig 引擎组件缺失（libblupig.so），请重新安装 APK")
        if (!exe.canExecute() && !exe.setExecutable(true)) throw EngineException("无法执行 blupig 引擎组件")

        val rawBudget = request.timeBudgetMs ?: request.strength.timeMs
        val configured = (rawBudget - 500L).coerceIn(80L, 300_000L)
        val ctx = coroutineContext
        val startedAt = System.nanoTime()
        val process = NativeLineProcess(exe, workDir, "blupig")
        try {
            process.send("START ${request.cols}")
            val startLine = process.readUntil(15_000L, { !ctx.isActive }) {
                it.trim().equals("OK", true) || it.startsWith("ERROR", true)
            }.first
            if (!startLine.trim().equals("OK", true)) throw EngineException("blupig 初始化失败：$startLine")
            process.send("INFO timeout_turn $configured")
            if (request.stones.isEmpty()) {
                process.send("BEGIN")
            } else {
                val lines = ArrayList<String>(request.stones.size + 2)
                lines.add("BOARD")
                for (m in request.stones) {
                    val flag = if (m.color == request.analyzingColor) 1 else 2
                    lines.add("${m.x},${m.y},$flag")
                }
                lines.add("DONE")
                process.sendBatch(lines)
            }
            onProgress(0, 1)
            val timeout = rawBudget + 12_000L
            val read = process.readUntil(timeout, { !ctx.isActive }) { line ->
                val t = line.trim()
                t.startsWith("ERROR", true) || MOVE_REGEX.matches(t)
            }
            val resultLine = read.first.trim()
            if (resultLine.equals("ERROR", true) || resultLine.startsWith("ERROR ", true)) {
                throw EngineException("blupig 计算失败：$resultLine（可能没有可落子的有效点）")
            }
            val match = MOVE_REGEX.matchEntire(resultLine) ?: throw EngineException("blupig 返回无法识别：$resultLine")
            val x = match.groupValues[1].toInt()
            val y = match.groupValues[2].toInt()
            if (x !in 0 until request.cols || y !in 0 until request.rows) {
                throw EngineException("blupig 返回越界坐标（$x,$y），已拒绝")
            }
            if (x < 0 || y < 0) throw EngineException("blupig 未给出有效落点")
            if (request.stones.any { it.x == x && it.y == y }) {
                throw EngineException("blupig 返回已占用点（$x,$y），已拒绝")
            }
            if (request.banned.any { it.first == x && it.second == y }) {
                throw EngineException("blupig 返回被禁用候选点（$x,$y），已拒绝")
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            val msgLines = read.second.filter { it.trim().startsWith("MESSAGE") }
            val msg = msgLines.lastOrNull().orEmpty()
            val depth = Regex("""\bd=(\d+)""").find(msg)?.groupValues?.get(1)?.toIntOrNull()
            val nodes = Regex("""\bnode_cnt=(\d+)""").find(msg)?.groupValues?.get(1)?.toLongOrNull()
            val evals = Regex("""\beval_cnt=(\d+)""").find(msg)?.groupValues?.get(1)?.toLongOrNull()
            val speed = if (nodes != null && elapsedMs > 0) nodes * 1000L / elapsedMs else null
            onProgress(1, 1)
            Recommendation(
                x = x,
                y = y,
                color = request.analyzingColor,
                strength = request.strength,
                elapsedMs = elapsedMs,
                evalText = null,
                windowCount = 1,
                tiled = false,
                evalScore = null,
                depth = depth,
                nodes = nodes,
                speed = speed,
                rawInfo = if (evals != null) msgLines + "eval_cnt=$evals" else msgLines
            )
        } finally {
            process.close()
        }
            }
        } finally {
            LocalInferenceCoordinator.endEngineTask()
        }
    }

    companion object {
        const val ENGINE_NAME = "blupig"
        const val ENGINE_VERSION = "gomoku-git"
        private val MOVE_REGEX = Regex("""^\s*(-?\d+)\s*,\s*(-?\d+)\s*$""")
    }
}