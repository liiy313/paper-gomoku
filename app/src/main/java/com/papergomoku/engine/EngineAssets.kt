package com.papergomoku.engine

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Rapfi 引擎资源（config.toml + 基础模型 + freestyle NNUE 权重）的下载、校验与本地安装。
 * 首次下载成功后全部保存在 filesDir/rapfi 下，后续分析完全离线。
 */
object EngineAssets {
    const val VERSION = "rapfi-0.44.01-mix9svq-freestyle-1"
    const val DOWNLOAD_URL = "https://aka.doubaocdn.com/s/jE9L2AoXpu"
    const val ASSET_SIZE = 9_629_985L
    const val ASSET_SHA256 = "de891168053cbed708a80c8a1cd592f341affc7a5912a2435a2aa6a3266569a7"

    const val CONFIG_SHA256 = "201e84bf4389988c026625e27427fe15002698476f00c57f1dd253cceddcfc13"
    const val MODEL_SHA256 = "b3425ab5dbb73b25aad6f1c816e4700438c1fca265bf7a9c42aa3c2c006444af"
    const val WEIGHT_SHA256 = "6bc0d1b0ff8e1d857f7f412923cd458f38f1a435087c91ae71fec3676c23ef62"

    const val MAX_DOWNLOAD_BYTES = 30L * 1024 * 1024

    val EXPECTED_FILES: Map<String, Long> = linkedMapOf(
        "config.toml" to 6_373L,
        "model210901.bin" to 25_896L,
        "mix9svqfreestyle_bsmix.bin.lz4" to 10_030_398L
    )

    val REQUIRED_SHA256: Map<String, String> = mapOf(
        "config.toml" to CONFIG_SHA256,
        "model210901.bin" to MODEL_SHA256,
        "mix9svqfreestyle_bsmix.bin.lz4" to WEIGHT_SHA256
    )

    fun engineDir(context: Context): File = File(context.filesDir, "rapfi")

    private fun markerFile(context: Context): File = File(engineDir(context), ".ready")

    /** JVM 界面测试可覆盖资源就绪状态；正式运行始终为 null，执行真实文件校验。 */
    @Volatile
    internal var testReadyOverride: Boolean? = null

    /** 检查本地引擎资源是否完整可用（无需联网）。 */
    fun hasValidAssets(context: Context): Boolean {
        testReadyOverride?.let { return it }
        val dir = engineDir(context)
        val marker = markerFile(context)
        if (!marker.isFile) return false
        val expectedMarker = "$VERSION|$ASSET_SHA256"
        if (marker.readText().trim() != expectedMarker) return false
        for ((name, size) in EXPECTED_FILES) {
            val file = File(dir, name)
            if (!file.isFile || file.length() != size) return false
        }
        return true
    }

    /**
     * 从网络下载并安装引擎资源。
     * 调用方应确保在 IO 线程执行。
     */
    fun downloadAndInstall(
        context: Context,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        val tempZip = File(context.cacheDir, "rapfi-assets-download.zip")
        if (tempZip.exists()) tempZip.delete()

        val connection = (java.net.URL(DOWNLOAD_URL).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PaperGomoku/1.0 (Android)")
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("服务器返回 HTTP $code")
            val total = if (connection.contentLengthLong > 0) connection.contentLengthLong else ASSET_SIZE
            if (total > MAX_DOWNLOAD_BYTES) throw IOException("资源包大小异常")

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(tempZip).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw java.util.concurrent.CancellationException("下载已取消")
                        val read = input.read(buffer)
                        if (read < 0) break
                        downloaded += read
                        if (downloaded > MAX_DOWNLOAD_BYTES) throw IOException("资源包超过大小限制")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        onProgress(downloaded, maxOf(total, downloaded))
                    }
                    output.fd.sync()
                }
            }

            if (downloaded != ASSET_SIZE) {
                tempZip.delete()
                throw IOException("资源包大小不符（应为 $ASSET_SIZE 字节，实际 $downloaded 字节）")
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(ASSET_SHA256, ignoreCase = true)) {
                tempZip.delete()
                throw IOException("SHA-256 校验失败，下载文件可能已损坏")
            }
        } catch (e: Exception) {
            tempZip.delete()
            throw e
        } finally {
            connection.disconnect()
        }

        try {
            installZip(context, tempZip)
        } finally {
            tempZip.delete()
        }
    }

    /** 使用安装包内置的备用资源完成离线安装（网络不可用时由用户主动选择）。 */
    fun installBundledFallback(context: Context) {
        val assets = context.assets
        val staging = prepareStaging(context)
        try {
            for (name in EXPECTED_FILES.keys) {
                val assetPath = "engine_fallback/$name"
                assets.open(assetPath).use { input ->
                    FileOutputStream(File(staging, name)).use { output -> input.copyTo(output, 64 * 1024) }
                }
            }
            assets.open("engine_fallback/NOTICE.txt").use { input ->
                FileOutputStream(File(staging, "NOTICE.txt")).use { output -> input.copyTo(output) }
            }
            verifyStaging(staging)
            promote(context, staging)
        } catch (e: Exception) {
            staging.deleteRecursively()
            if (e is IOException) throw e else throw IOException("内置资源安装失败：${e.message}", e)
        }
    }

    private fun installZip(context: Context, zipFile: File) {
        val staging = prepareStaging(context)
        val allowList = EXPECTED_FILES.keys + "NOTICE.txt"
        try {
            ZipInputStream(FileInputStream(zipFile)).use { zip ->
                var entry = zip.nextEntry
                var extractedCount = 0
                while (entry != null) {
                    val rawName = entry.name.replace('\\', '/')
                    val name = rawName.substringAfterLast('/')
                    if (!entry.isDirectory && rawName == name && name in allowList) {
                        val target = File(staging, name)
                        var written = 0L
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val read = zip.read(buffer)
                                if (read < 0) break
                                written += read
                                if (written > 15L * 1024 * 1024) throw IOException("资源条目过大：$name")
                                output.write(buffer, 0, read)
                            }
                        }
                        extractedCount++
                    }
                    entry = zip.nextEntry
                }
                if (extractedCount < EXPECTED_FILES.size) {
                    throw IOException("资源包缺少必要文件")
                }
            }
            verifyStaging(staging)
            promote(context, staging)
        } catch (e: Exception) {
            staging.deleteRecursively()
            if (e is IOException) throw e else throw IOException("资源解压失败：${e.message}", e)
        }
    }

    private fun prepareStaging(context: Context): File {
        val staging = File(context.filesDir, "rapfi.staging")
        staging.deleteRecursively()
        if (!staging.mkdirs()) throw IOException("无法创建引擎资源目录")
        return staging
    }

    private fun verifyStaging(staging: File) {
        for ((name, size) in EXPECTED_FILES) {
            val file = File(staging, name)
            if (!file.isFile) throw IOException("缺少引擎文件：$name")
            if (file.length() != size) throw IOException("引擎文件大小不符：$name")
            val expectedHash = REQUIRED_SHA256.getValue(name)
            val actualHash = sha256(file)
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                throw IOException("引擎文件完整性校验失败：$name")
            }
        }
    }

    private fun promote(context: Context, staging: File) {
        val target = engineDir(context)
        val backup = File(context.filesDir, "rapfi.old")
        backup.deleteRecursively()
        if (target.exists() && !target.renameTo(backup)) {
            target.deleteRecursively()
        }
        if (!staging.renameTo(target)) {
            throw IOException("无法写入引擎资源目录")
        }
        markerFile(context).writeText("$VERSION|$ASSET_SHA256")
        backup.deleteRecursively()
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}