package com.papergomoku.engine

import com.papergomoku.llm.LocalInferenceCoordinator

import android.content.Context
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** 发给引擎的不可变局面快照，避免分析线程与界面线程同时访问 GameState。 */
data class AnalysisRequest(
    val cols: Int,
    val rows: Int,
    val stones: List<Move>,
    val analyzingColor: Int,
    val strength: Strength,
    /** 专业模式：禁止引擎落在这些实际棋盘坐标（用于生成第 2/3 候选或复核）。 */
    val banned: List<Pair<Int, Int>> = emptyList(),
    /** 专业模式：覆盖默认时间预算（毫秒，按窗口均分）。 */
    val timeBudgetMs: Long? = null,
    /** 专业模式：覆盖最大搜索深度。 */
    val maxDepthOverride: Int? = null
) {
    companion object {
        fun from(state: GameState): AnalysisRequest = AnalysisRequest(
            cols = state.cols,
            rows = state.rows,
            stones = state.stones(),
            analyzingColor = state.toMove,
            strength = state.strength
        )
    }
}

/** 自动对弈流程使用的引擎接口；测试可注入确定性假引擎，正式运行使用 [RapfiEngine]。 */
interface GomokuEngine {
    suspend fun analyze(
        request: AnalysisRequest,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): Recommendation
}

/**
 * 真正调用 Rapfi 原生可执行文件的引擎封装。
 * 可执行文件以 librapfi.so 名义随 APK 打包并释放到 nativeLibraryDir。
 * 每次分析启动一个 Rapfi 进程，多个局部窗口复用同一进程。
 */
class RapfiEngine(
    private val context: Context,
    private val binaryOverride: File? = null,
    private val engineDirOverride: File? = null
) : GomokuEngine {

    private val engineDir: File get() = engineDirOverride ?: EngineAssets.engineDir(context)

    private val binary: File
        get() = binaryOverride ?: File(context.applicationInfo.nativeLibraryDir, "librapfi.so")

    override suspend fun analyze(
        request: AnalysisRequest,
        onProgress: (completed: Int, total: Int) -> Unit
    ): Recommendation {
        LocalInferenceCoordinator.beginEngineTask()
        try {
            return withContext(Dispatchers.IO) {
        if (!EngineAssets.hasValidAssets(context)) {
            throw EngineException("引擎资源尚未下载，请先下载离线引擎")
        }
        val exe = binary
        if (!exe.isFile) {
            throw EngineException("Rapfi 引擎组件缺失，请重新安装应用")
        }
        if (!exe.canExecute() && !exe.setExecutable(true)) {
            throw EngineException("无法执行 Rapfi 引擎组件")
        }

        val ctx = coroutineContext
        val windows = RapfiPlanner.buildWindows(request.cols, request.rows, request.stones)
        if (windows.isEmpty()) throw EngineException("没有可分析的棋盘区域")
        val occupied = RapfiPlanner.occupiedKeys(request.stones)

        val startedAt = System.nanoTime()
        val results = ArrayList<WindowResult>(windows.size)
        val session = NativeSession(exe, engineDir)
        try {
            for ((index, window) in windows.withIndex()) {
                coroutineContext.ensureActive()
                onProgress(index, windows.size)
                results.add(runWindow(session, window, request, windows.size) { !ctx.isActive })
            }
            onProgress(windows.size, windows.size)
        } finally {
            session.close()
        }

        val best = RapfiPlanner.chooseBest(results, request.cols, request.rows, occupied)
            ?: throw EngineException("AI 没有给出有效范围内的落点，请检查棋局后重试")
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        
        Recommendation(
            x = best.globalX,
            y = best.globalY,
            color = request.analyzingColor,
            strength = request.strength,
            elapsedMs = elapsedMs,
            evalText = best.evalText,
            windowCount = windows.size,
            tiled = windows.size > 1 || windows[0].width < request.cols || windows[0].height < request.rows,
            evalScore = best.evalScore,
            depth = best.depth,
            nodes = best.nodes,
            speed = best.speed,
            rawInfo = best.rawInfo
        )
            }
        } finally {
            LocalInferenceCoordinator.endEngineTask()
        }
    }

    private fun runWindow(
        session: NativeSession,
        window: AnalysisWindow,
        request: AnalysisRequest,
        windowCount: Int,
        isCancelled: () -> Boolean
    ): WindowResult {
        val carrier = RapfiPlanner.carrierSize(window)
        require(carrier in 5..RapfiPlanner.MAX_ENGINE_SIDE) { "承载棋盘尺寸非法：$carrier" }

        session.send("START $carrier")
        val startLine = session.readUntil(20_000L, isCancelled) {
            it.equals("OK", ignoreCase = true) || it.startsWith("ERROR", ignoreCase = true)
        }.first
        if (!startLine.equals("OK", ignoreCase = true)) {
            throw EngineException("Rapfi 无法初始化 ${carrier}×$carrier 棋盘：$startLine")
        }

        val defaultTime = request.strength.perWindowTimeMs(windowCount)
        val timeMs = request.timeBudgetMs?.let { (it / windowCount).coerceAtLeast(120L) } ?: defaultTime
        session.send("INFO rule 0") // 0 = Freestyle（自由五子棋，无禁手）
        session.send("INFO timeout_turn $timeMs")
        session.send("INFO max_depth ${request.maxDepthOverride ?: request.strength.maxDepth}")
        session.send("INFO max_memory 67108864")

        // 核心适配：把正方形承载棋盘中超出实际窗口的格子全部列为禁落点；
        // 专业模式还会把已禁用的候选点（如生成第二/第三候选时）一起封禁。
        session.send("YXBLOCKRESET")
        val padding = ArrayList(RapfiPlanner.paddingTokens(window))
        for ((bx, by) in request.banned) {
            if (window.contains(bx, by)) {
                padding.add("${bx - window.x0},${by - window.y0}")
            }
        }
        if (padding.isNotEmpty()) {
            val blockLines = ArrayList<String>(padding.size + 2)
            blockLines.add("YXBLOCK")
            blockLines.addAll(padding.distinct())
            blockLines.add("DONE")
            session.sendBatch(blockLines)
        }

        val tokens = RapfiPlanner.windowBoardTokens(window, request.stones, request.analyzingColor)
        val boardLines = ArrayList<String>(tokens.size + 2)
        boardLines.add("BOARD")
        boardLines.addAll(tokens)
        boardLines.add("DONE")
        session.sendBatch(boardLines)

        val messages = ArrayList<String>()
        val resultLine = session.readUntil(timeMs + 25_000L, isCancelled) { line ->
            line.startsWith("ERROR", ignoreCase = true) || MOVE_REGEX.matches(line)
        }.also { read ->
            messages.addAll(read.second)
        }.first

        if (resultLine.startsWith("ERROR", ignoreCase = true)) {
            throw EngineException("Rapfi 计算失败：$resultLine")
        }
        val match = MOVE_REGEX.matchEntire(resultLine.trim())
            ?: throw EngineException("Rapfi 返回了无法识别的结果：$resultLine")
        val localX = match.groupValues[1].toInt()
        val localY = match.groupValues[2].toInt()

        // 二次防线：即使引擎内部出问题，也绝不接受实际有效区域外的坐标。
        if (localX !in 0 until window.width || localY !in 0 until window.height) {
            throw EngineException("引擎返回了实际棋盘范围外的坐标（$localX,$localY），已拒绝采用")
        }

        val parsedEval = RapfiPlanner.parseEval(messages)
        val metrics = RapfiPlanner.parseMetrics(messages)
        return WindowResult(
            window = window,
            localX = localX,
            localY = localY,
            evalScore = parsedEval?.first,
            evalText = parsedEval?.second,
            depth = metrics?.depth,
            nodes = metrics?.nodes,
            speed = metrics?.speed,
            rawInfo = messages.filter { it.contains("MESSAGE", ignoreCase = true) }
        )
    }

    private class NativeSession(binary: File, workDir: File) : Closeable {
        private val process: Process
        private val writer: BufferedWriter
        private val queue = LinkedBlockingQueue<String>()
        private val readerThread: Thread

        init {
            val builder = ProcessBuilder(binary.absolutePath)
            builder.directory(workDir)
            builder.redirectErrorStream(true)
            val env = builder.environment()
            val libDir = binary.parentFile?.absolutePath.orEmpty()
            val oldPath = env["LD_LIBRARY_PATH"]
            env["LD_LIBRARY_PATH"] = if (oldPath.isNullOrEmpty()) libDir else "$libDir:$oldPath"
            process = try {
                builder.start()
            } catch (e: Exception) {
                throw EngineException("无法启动 Rapfi 引擎进程：${e.message}")
            }
            writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
            readerThread = Thread({
                try {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            queue.put(line)
                        }
                    }
                } catch (_: Exception) {
                    // 进程关闭或取消时忽略读取异常
                } finally {
                    runCatching { queue.put(EOF_SENTINEL) }
                }
            }, "rapfi-engine-reader").apply {
                isDaemon = true
                start()
            }
        }

        fun send(line: String) {
            try {
                writer.write(line)
                writer.newLine()
                writer.flush()
            } catch (e: Exception) {
                throw EngineException("向 Rapfi 发送指令失败：${e.message}")
            }
        }

        fun sendBatch(lines: List<String>) {
            try {
                for (line in lines) {
                    writer.write(line)
                    writer.newLine()
                }
                writer.flush()
            } catch (e: Exception) {
                throw EngineException("向 Rapfi 发送棋局失败：${e.message}")
            }
        }

        fun readUntil(
            timeoutMs: Long,
            isCancelled: () -> Boolean,
            predicate: (String) -> Boolean
        ): Pair<String, List<String>> {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            val seen = ArrayList<String>()
            while (true) {
                if (isCancelled()) throw EngineException("分析已取消")
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) throw EngineException("Rapfi 响应超时，请重试")
                val slice = minOf(remaining, TimeUnit.MILLISECONDS.toNanos(80L))
                val line = try {
                    queue.poll(slice, TimeUnit.NANOSECONDS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw EngineException("分析已取消")
                } ?: continue
                if (line == EOF_SENTINEL) {
                    throw EngineException("Rapfi 引擎意外退出，请重试")
                }
                seen.add(line)
                if (predicate(line)) return line to seen
            }
        }

        override fun close() {
            runCatching { send("END") }
            runCatching { writer.close() }
            runCatching { process.destroy() }
            runCatching {
                if (!process.waitFor(400, TimeUnit.MILLISECONDS)) process.destroyForcibly()
            }
            readerThread.interrupt()
        }

        companion object {
            private const val EOF_SENTINEL = "\u0000__RAPFI_EOF__"
        }
    }

    companion object {
        private val MOVE_REGEX = Regex("""^\s*(-?\d+)\s*,\s*(-?\d+)\s*$""")
    }
}