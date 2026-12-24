package com.papergomoku.engine

import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Gomocup 协议子进程的逐行读写封装。
 * 使用 ISO-8859-1 逐字节解码，避免 PentaZen 的个别二进制深度字节被 UTF-8 替换后丢失信息。
 */
internal class NativeLineProcess(
    binary: File,
    workDir: File,
    private val tag: String
) : Closeable {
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
            throw EngineException("无法启动 $tag 进程：${e.message}")
        }
        writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.ISO_8859_1))
        readerThread = Thread({
            try {
                BufferedInputStream(process.inputStream).use { input ->
                    val buf = ByteArrayOutputStream()
                    val one = ByteArray(1)
                    while (true) {
                        val read = input.read()
                        if (read < 0) {
                            if (buf.size() > 0) queue.put(buf.toString("ISO-8859-1"))
                            break
                        }
                        if (read == '\n'.code) {
                            val line = buf.toString("ISO-8859-1").trimEnd('\r')
                            buf.reset()
                            queue.put(line)
                        } else {
                            buf.write(read)
                        }
                    }
                }
            } catch (_: Exception) {
                // 关闭或取消时忽略
            } finally {
                runCatching { queue.put(EOF_SENTINEL) }
            }
        }, "$tag-reader").apply {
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
            throw EngineException("向 $tag 发送指令失败：${e.message}")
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
            throw EngineException("向 $tag 发送棋盘失败：${e.message}")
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
            if (remaining <= 0L) throw EngineException("$tag 响应超时，请重试")
            val slice = minOf(remaining, TimeUnit.MILLISECONDS.toNanos(80L))
            val line = try {
                queue.poll(slice, TimeUnit.NANOSECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw EngineException("分析已取消")
            } ?: continue
            if (line == EOF_SENTINEL) throw EngineException("$tag 引擎意外退出，请重试")
            seen.add(line)
            if (predicate(line)) return line to seen
        }
    }

    override fun close() {
        runCatching { send("END") }
        runCatching { writer.close() }
        runCatching { process.destroy() }
        runCatching { if (!process.waitFor(350, TimeUnit.MILLISECONDS)) process.destroyForcibly() }
        readerThread.interrupt()
    }

    companion object {
        private const val EOF_SENTINEL = "\u0000__NATIVE_LINE_EOF__"
    }
}