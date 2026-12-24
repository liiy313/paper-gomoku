package com.papergomoku.llm

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * llama-cli 常驻会话：模型只加载一次；每轮 /clear 清上下文，保留已加载权重。
 * simple-io 下每次回答结束后 CLI 输出 "\n> " 等待下一行，该提示符是本轮的可靠结束边界。
 */
internal class ResidentLlamaSession private constructor(
    private val modelId: String,
    private val process: Process,
) : Closeable {
    private val outputLock = Object()
    private val output = StringBuilder()
    private val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
    private val closed = AtomicBoolean(false)
    val isAlive: Boolean get() = !closed.get() && process.isAlive

    private val reader = Thread({
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                val chunk = CharArray(4096)
                while (true) {
                    val n = r.read(chunk)
                    if (n < 0) break
                    synchronized(outputLock) {
                        output.append(chunk, 0, n)
                        outputLock.notifyAll()
                    }
                }
            }
        } catch (_: Exception) {
            // close()/destroyForcibly() 会关闭流；等待方通过 process.isAlive 和关闭状态退出。
        } finally {
            synchronized(outputLock) { outputLock.notifyAll() }
        }
    }, "llama-resident-reader").apply {
        isDaemon = true
        start()
    }

    data class RawGeneration(
        val raw: String,
        val prompt: String,
        val elapsedMs: Long,
        val peakRssMb: Long?,
    )

    fun awaitReady(timeoutMs: Long, isCancelled: () -> Boolean) {
        awaitPrompt(0, timeoutMs, isCancelled)
        discardOutput()
    }

    fun generate(prompt: String, timeoutMs: Long, isCancelled: () -> Boolean): RawGeneration {
        check(!closed.get() && process.isAlive) { "本地模型常驻进程已关闭" }
        val startedAt = System.nanoTime()
        val rss = RssProbe(process).apply { start() }
        try {
            sendLine("/clear")
            val clearEnd = awaitPrompt(0, timeoutMs, isCancelled)
            synchronized(outputLock) {
                // /clear 的回执已经完成，只保留提示符之后的位置作为新请求边界。
                output.delete(0, clearEnd + PROMPT_MARKER.length)
            }
            val wirePrompt = prompt.replace(Regex("[\\r\\n]+"), "；").trim()
            check(wirePrompt.isNotEmpty()) { "空提示词" }
            sendLine(wirePrompt)
            val answerEnd = awaitPrompt(0, timeoutMs, isCancelled)
            val raw = synchronized(outputLock) { output.substring(0, answerEnd) }
            discardOutput()
            return RawGeneration(
                raw = raw,
                prompt = wirePrompt,
                elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L,
                peakRssMb = rss.peakKb.get().takeIf { it > 0 }?.div(1024L),
            )
        } catch (t: Throwable) {
            close()
            throw t
        } finally {
            rss.close()
        }
    }

    private fun sendLine(text: String) {
        try {
            writer.write(text)
            writer.newLine()
            writer.flush()
        } catch (e: Exception) {
            throw IOException("无法向本地模型常驻进程发送请求：${e.message}", e)
        }
    }

    /** 返回提示符起点。等待期间响应取消、进程退出和硬超时，不会无限占用模型。 */
    private fun awaitPrompt(fromIndex: Int, timeoutMs: Long, isCancelled: () -> Boolean): Int {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            synchronized(outputLock) {
                val at = output.indexOf(PROMPT_MARKER, fromIndex)
                if (at >= 0) return at
                if (isCancelled()) throw CancellationException("本地模型推理已取消")
                if (closed.get() || !process.isAlive) {
                    val tail = output.toString().takeLast(240).replace('\n', ' ')
                    throw IOException("本地模型常驻进程已退出${if (tail.isBlank()) "" else "：$tail"}")
                }
                if (System.nanoTime() > deadline) {
                    throw IOException("本地模型推理超时（${timeoutMs / 1000} 秒）")
                }
                try {
                    outputLock.wait(50L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw CancellationException("本地模型推理已中断")
                }
            }
        }
    }

    private fun discardOutput() {
        synchronized(outputLock) { output.setLength(0) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            writer.write("/exit")
            writer.newLine()
            writer.flush()
        }
        process.destroyForcibly()
        runCatching { writer.close() }
        synchronized(outputLock) { outputLock.notifyAll() }
        reader.interrupt()
        ModelRuntime.endResident(modelId)
    }

    private class RssProbe(process: Process) : Closeable {
        private val pid = runCatching {
            (Process::class.java.getMethod("pid").invoke(process) as Number).toLong()
        }.getOrNull()
        val peakKb = AtomicLong(0L)
        @Volatile private var running = true
        private var thread: Thread? = null

        fun start() {
            val id = pid ?: return
            thread = Thread({
                val status = File("/proc/$id/status")
                while (running) {
                    runCatching {
                        status.forEachLine { line ->
                            if (line.startsWith("VmRSS:")) {
                                val kb = line.removePrefix("VmRSS:").trim().substringBefore(' ').toLongOrNull() ?: return@forEachLine
                                var prev: Long
                                do {
                                    prev = peakKb.get()
                                } while (kb > prev && !peakKb.compareAndSet(prev, kb))
                            }
                        }
                    }
                    try { Thread.sleep(80L) } catch (_: InterruptedException) { break }
                }
            }, "llama-resident-rss").apply { isDaemon = true; start() }
        }

        override fun close() {
            running = false
            thread?.interrupt()
            runCatching { thread?.join(160L) }
        }
    }

    companion object {
        private const val PROMPT_MARKER = "\n> "

        fun start(
            spec: LocalModelSpec,
            system: String,
            maxTokens: Int,
            threads: Int,
            exe: File,
            model: File,
            workingDir: File,
            nativeLibraryDir: String?,
            timeoutMs: Long,
            isCancelled: () -> Boolean,
            onCreated: (ResidentLlamaSession) -> Unit,
        ): ResidentLlamaSession {
            val temperature = if (spec.id == ModelCatalog.DEEPSEEK_ID) "0.0" else "0.2"
            val cmd = mutableListOf(
                exe.absolutePath,
                "-m", model.absolutePath,
                "-sys", system,
                "-n", maxTokens.toString(),
                "-c", "2048",
                "-t", threads.toString(),
                "--temp", temperature,
                "--top-p", "0.9",
                "--simple-io",
                "--repeat-penalty", "1.18",
                "-co", "off",
                "--no-warmup",
            )
            if (spec.id == ModelCatalog.DEEPSEEK_ID) {
                // 与单次推理共用真实思考预算，避免常驻问棋把所有 token 耗在思考段。
                cmd.add("--reasoning-budget")
                cmd.add(LlamaCli.DEEPSEEK_REASONING_BUDGET.toString())
            }
            // 不再覆盖 DeepSeek 的 GGUF 原生模板；只有确有配置的其他模型才添加。
            spec.chatTemplate?.let {
                cmd.add("--chat-template")
                cmd.add(it)
            }
            val builder = ProcessBuilder(cmd)
                .directory(workingDir)
                .redirectErrorStream(true)
            val env = builder.environment()
            val oldPath = env["LD_LIBRARY_PATH"]
            val dirs = listOfNotNull(nativeLibraryDir?.takeIf { it.isNotBlank() }, oldPath?.takeIf { it.isNotBlank() })
            if (dirs.isNotEmpty()) env["LD_LIBRARY_PATH"] = dirs.joinToString(":")
            val process = try {
                builder.start()
            } catch (e: Exception) {
                throw IOException("无法启动本地语言模型常驻进程：${e.message}", e)
            }
            ModelRuntime.beginResident(spec.id)
            val session = ResidentLlamaSession(spec.id, process)
            onCreated(session)
            try {
                session.awaitReady(timeoutMs, isCancelled)
                return session
            } catch (t: Throwable) {
                session.close()
                throw t
            }
        }
    }
}
