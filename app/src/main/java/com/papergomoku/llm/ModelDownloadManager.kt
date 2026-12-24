package com.papergomoku.llm

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

enum class ModelStatus { NOT_DOWNLOADED, PARTIAL, READY, CORRUPT }

data class ModelDownloadProgress(
    val downloaded: Long,
    val total: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long
) {
    val percent: Int get() = if (total > 0) ((downloaded * 100L) / total).coerceIn(0, 100).toInt() else 0
}

/**
 * 本地语言模型资源管理：
 *  - filesDir/llm-models 永久缓存；下载到 .part，支持 HTTP Range 断点续传（暂停/继续/重试）；
 *  - 下载完整后做 SHA-256 与字节数校验，只有通过才原子替换正式文件；
 *  - 更新失败时旧的已校验模型保持不动；绝不擅自删除旧模型。
 */
class ModelDownloadManager(private val context: Context) {
    private val dir: File get() = File(context.filesDir, "llm-models")
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    fun modelFile(spec: LocalModelSpec): File = File(dir, spec.fileName)
    fun partFile(spec: LocalModelSpec): File = File(dir, spec.fileName + ".part")
    private fun metaFile(spec: LocalModelSpec): File = File(dir, spec.id + ".meta")

    fun metaSignature(spec: LocalModelSpec): String = "${spec.version}|${spec.sizeBytes}|${spec.sha256}"

    fun status(spec: LocalModelSpec): ModelStatus {
        val f = modelFile(spec)
        if (f.isFile) {
            if (f.length() != spec.sizeBytes) return ModelStatus.CORRUPT
            val meta = metaFile(spec)
            if (!meta.isFile || meta.readText().trim() != metaSignature(spec)) return ModelStatus.CORRUPT
            return ModelStatus.READY
        }
        return if (partFile(spec).isFile && partFile(spec).length() > 0) ModelStatus.PARTIAL else ModelStatus.NOT_DOWNLOADED
    }

    fun isReady(spec: LocalModelSpec): Boolean = status(spec) == ModelStatus.READY

    fun partsDescription(spec: LocalModelSpec): String {
        val part = partFile(spec)
        return if (part.isFile) "已下载缓存 ${part.length() / 1048576.0} MB，可继续" else ""
    }

    fun deleteModel(spec: LocalModelSpec) {
        modelFile(spec).delete()
        partFile(spec).delete()
        metaFile(spec).delete()
    }

    fun deletePartial(spec: LocalModelSpec) {
        partFile(spec).delete()
    }

    /**
     * 下载或更新。若已有完整旧模型，会先下到 .part，校验通过后才原子替换；任何失败都不会破坏旧模型。
     * 暂停/取消：抛出 CancellationException，.part 保留供下次 Range 续传。
     */
    fun download(
        spec: LocalModelSpec,
        onProgress: (ModelDownloadProgress) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建模型目录")
        val part = partFile(spec)
        val needed = (spec.sizeBytes - (if (part.isFile) part.length() else 0L)).coerceAtLeast(0L)
        if (dir.usableSpace in 1 until needed + 32L * 1024 * 1024) {
            throw IOException("手机存储空间不足：还需要约 ${formatMb(needed)}，请清理空间后重试")
        }
        var lastError: Exception? = null
        for (url in spec.downloadUrls) {
            try {
                downloadFrom(url, spec, part, onProgress, isCancelled)
                lastError = null
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (isCancelled()) throw CancellationException("下载已暂停，可从断点继续")
                // 尝试下一个镜像；保留 .part 以支持断点
            }
        }
        if (lastError != null) {
            throw IOException(lastError.message ?: "网络连接失败（已保留断点缓存，可重试或切换网络）")
        }
        if (isCancelled()) throw CancellationException("下载已暂停，可从断点继续")
        if (!part.isFile || part.length() != spec.sizeBytes) {
            throw IOException("模型文件大小不符：期望 ${spec.sizeBytes}，实际 ${if (part.isFile) part.length() else 0}")
        }
        val actualHash = sha256(part)
        if (!actualHash.equals(spec.sha256, ignoreCase = true)) {
            // 损坏的断点缓存不可继续使用
            part.delete()
            throw IOException("SHA-256 校验失败：下载文件已损坏，已丢弃缓存，请重试")
        }
        promote(spec, part)
        onProgress(ModelDownloadProgress(spec.sizeBytes, spec.sizeBytes, 0L, 0L))
    }

    private fun downloadFrom(
        urlString: String,
        spec: LocalModelSpec,
        part: File,
        onProgress: (ModelDownloadProgress) -> Unit,
        isCancelled: () -> Boolean
    ) {
        var existing = if (part.isFile) part.length() else 0L
        if (existing > spec.sizeBytes) {
            part.delete()
            existing = 0L
        }
        if (existing == spec.sizeBytes) return
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PaperGomoku/2.0 (Android; local model downloader)")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Encoding", "identity")
            if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val code = conn.responseCode
            if (code == 416 && existing == spec.sizeBytes) return
            if (code !in 200..299) throw IOException("服务器返回 HTTP $code")
            val append = code == 206
            val start = if (append) existing else 0L
            FileOutputStream(part, append).use { output ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var written = start
                    var lastCallback = 0L
                    val beginNs = System.nanoTime()
                    var bytesThisRun = 0L
                    while (true) {
                        if (isCancelled()) throw CancellationException("下载已暂停，可从断点继续")
                        val read = input.read(buf)
                        if (read < 0) break
                        written += read
                        bytesThisRun += read
                        if (written > spec.sizeBytes) throw IOException("服务器返回的数据超过预期大小")
                        output.write(buf, 0, read)
                        val now = System.nanoTime()
                        if (now - lastCallback >= 200_000_000L || written == spec.sizeBytes) {
                            lastCallback = now
                            val elapsed = (now - beginNs).coerceAtLeast(1L) / 1_000_000_000.0
                            val speed = (bytesThisRun / elapsed).toLong().coerceAtLeast(0L)
                            val remain = (spec.sizeBytes - written).coerceAtLeast(0L)
                            val eta = if (speed > 0) remain / speed else -1L
                            onProgress(ModelDownloadProgress(written, spec.sizeBytes, speed, eta))
                        }
                    }
                    output.fd.sync()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun promote(spec: LocalModelSpec, part: File) {
        val target = modelFile(spec)
        val old = File(dir, spec.fileName + ".old")
        old.delete()
        val hadOld = target.isFile
        if (hadOld && !target.renameTo(old)) {
            throw IOException("无法备份旧模型，已保留原模型与下载缓存")
        }
        if (!part.renameTo(target)) {
            if (hadOld && old.isFile) old.renameTo(target)
            throw IOException("无法写入模型文件，已恢复原模型")
        }
        runCatching { metaFile(spec).writeText(metaSignature(spec)) }.onFailure {
            // meta 写入失败按未就绪处理，文件保留；回滚旧模型
            target.delete()
            if (hadOld && old.isFile) old.renameTo(target)
            throw IOException("无法写入模型校验记录：${it.message}")
        }
        old.delete()
    }

    fun verifyFull(spec: LocalModelSpec): Boolean {
        val f = modelFile(spec)
        if (!f.isFile || f.length() != spec.sizeBytes) return false
        val hash = runCatching { sha256(f) }.getOrNull() ?: return false
        if (!hash.equals(spec.sha256, ignoreCase = true)) return false
        runCatching { metaFile(spec).writeText(metaSignature(spec)) }
        return true
    }

    fun recordInference(modelId: String, elapsedMs: Long, tokensPerSec: Double?) {
        prefs.edit()
            .putLong("last_ms_$modelId", elapsedMs)
            .putLong("last_at_$modelId", System.currentTimeMillis())
            .putFloat("last_tps_$modelId", tokensPerSec?.toFloat() ?: -1f)
            .apply()
    }

    fun lastInference(modelId: String): Triple<Long, Long, Double?>? {
        val at = prefs.getLong("last_at_$modelId", -1L)
        if (at <= 0) return null
        val ms = prefs.getLong("last_ms_$modelId", 0L)
        val tpsRaw = prefs.getFloat("last_tps_$modelId", -1f)
        return Triple(ms, at, if (tpsRaw > 0) tpsRaw.toDouble() else null)
    }

    companion object {
        private const val PREFS = "paper_gomoku_llm"

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun formatMb(bytes: Long): String = String.format(java.util.Locale.US, "%.2f MB", bytes / 1048576.0)
    }
}