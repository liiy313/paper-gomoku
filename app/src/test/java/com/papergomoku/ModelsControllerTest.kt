package com.papergomoku

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.ModelRuntime
import com.papergomoku.llm.ModelStatus
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ThreatDetector
import com.papergomoku.service.LlmTestRecord
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.v3.models.ModelBenchmarkRunner
import com.papergomoku.v3.models.ModelLoadObservation
import com.papergomoku.v3.models.ModelLoadProbe
import com.papergomoku.v3.models.ModelMessageSeverity
import com.papergomoku.v3.models.ModelsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * M4 模型管理控制器测试（Robolectric，非真机）：
 * 使用本机回环 HTTP 服务器真实跑 ModelDownloadManager 的下载/暂停/续传/取消/SHA-256/失败重试；
 * 使用真实文件系统与 meta 签名驱动状态机，使用可注入假 probe/benchmark 验证加载/卸载/实测编排。
 * 真实 llama-cli 三模型加载与截图由 V3ModelsRealScreenshotTest 覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ModelsControllerTest {

    private lateinit var app: Application
    private lateinit var manager: ModelDownloadManager
    private lateinit var settings: ProSettings
    private lateinit var scope: CoroutineScope
    private lateinit var fakeBinary: File
    private lateinit var servers: MutableList<TinyHttpServer>
    private var controller: ModelsController? = null

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_llm", Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "llm-models").deleteRecursively()
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        ProStore.liveReview = null
        ProStore.updateBoard(GameState(15, 15))
        ModelRuntime.resetForTest()
        manager = ModelDownloadManager(app)
        settings = ProSettings(app)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        fakeBinary = File(app.filesDir, "fake-llama-cli").apply {
            parentFile?.mkdirs()
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }
        servers = mutableListOf()
    }

    @After
    fun tearDown() {
        controller?.dispose()
        controller = null
        scope.cancel()
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        ProStore.liveReview = null
        ModelRuntime.resetForTest()
        servers.forEach { it.stop() }
        File(app.filesDir, "llm-models").deleteRecursively()
    }

    private fun newServer(payload: ByteArray) = TinyHttpServer(payload).also { servers.add(it) }

    private fun testSpec(
        id: String,
        fileName: String,
        payload: ByteArray,
        urls: List<String>,
        version: String = "m4-test-v1",
    ): LocalModelSpec = LocalModelSpec(
        id = id,
        role = "测试语言模型",
        roleShort = "测试",
        displayName = "M4 Test $id",
        family = "测试族",
        fileName = fileName,
        sizeBytes = payload.size.toLong(),
        sha256 = sha256(payload),
        license = "Apache-2.0",
        sourceUrl = "https://example.invalid/repo",
        version = version,
        quant = "Q4_0（测试）",
        downloadUrls = urls,
    )

    private fun makeReady(spec: LocalModelSpec, payload: ByteArray) {
        val dir = File(app.filesDir, "llm-models").apply { mkdirs() }
        File(dir, spec.fileName).writeBytes(payload)
        File(dir, spec.id + ".meta").writeText(manager.metaSignature(spec))
    }

    private fun newController(
        specs: List<LocalModelSpec>,
        loadProbe: ModelLoadProbe? = null,
        benchmarkRunner: ModelBenchmarkRunner? = null,
    ): ModelsController {
        val probe = loadProbe ?: ModelLoadProbe { _, isCancelled ->
            while (!isCancelled()) delay(5)
            throw CancellationException("cancelled")
        }
        val bench = benchmarkRunner ?: ModelBenchmarkRunner { spec, _, _ ->
            LlmTestRecord(spec.id, spec.displayName, true, true, 0, 100, 12.5, 128, "ok", System.currentTimeMillis())
        }
        return ModelsController(
            context = app,
            scope = scope,
            specs = specs,
            manager = manager,
            settings = settings,
            llm = LlamaCli(app, binaryOverride = fakeBinary),
            loadProbe = probe,
            benchmarkRunner = bench,
        ).also { controller = it }
    }

    private fun waitFor(message: String, timeoutMs: Long = 12_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(message, condition())
    }

    private fun state(id: String): com.papergomoku.v3.models.ModelCardState =
        controller!!.modelState(id) ?: error("missing state $id")

    @Test
    fun downloadCompletesWithRealHttpAndSha256Verification() {
        val payload = ByteArray(300_000) { (it % 251).toByte() }
        val server = newServer(payload)
        val spec = testSpec("dl-ok", "dl-ok.gguf", payload, listOf(server.url("/model.gguf")))
        val c = newController(listOf(spec))

        c.download(spec.id)
        waitFor("下载应完成并进入 READY") {
            val s = state(spec.id)
            s.status == ModelStatus.READY && !s.downloading && s.message.contains("已下载并通过")
        }
        shadowOf(Looper.getMainLooper()).idle()

        val s = state(spec.id)
        assertEquals(true, s.verified)
        assertEquals(ModelStatus.READY, s.status)
        assertEquals(payload.size.toLong(), manager.modelFile(spec).length())
        assertTrue(s.message.contains("SHA-256"))
        assertEquals(ModelMessageSeverity.SUCCESS, s.messageSeverity)
        assertFalse(manager.partFile(spec).exists())
        assertTrue(server.requestCount.get() >= 1)
        assertFalse(s.loaded)
        assertFalse(s.inferencing)
    }

    @Test
    fun pauseKeepsPartThenResumeSendsRangeAndCompletes() {
        val payload = ByteArray(320_000) { ((it * 7) % 253).toByte() }
        val server = newServer(payload).apply {
            chunkSize = 16 * 1024
            chunkDelayMs = 35
        }
        val spec = testSpec("pause-resume", "pause-resume.gguf", payload, listOf(server.url("/model.gguf")))
        val c = newController(listOf(spec))

        c.download(spec.id)
        waitFor("等待已写入部分数据", timeoutMs = 8_000) {
            val s = state(spec.id)
            s.downloading && (s.progress?.downloaded ?: 0L) > 0L
        }
        c.pauseDownload(spec.id)
        waitFor("暂停后应保留 .part 且不处于下载中", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.downloading && s.status == ModelStatus.PARTIAL && s.message.startsWith("已暂停")
        }
        val s = state(spec.id)
        val partLen = manager.partFile(spec).length()
        assertTrue("暂停应保留断点缓存，实际 $partLen", partLen in 1 until payload.size)
        assertTrue("暂停提示应说明保留断点：${s.message}", s.message.contains("已暂停"))
        assertEquals(ModelMessageSeverity.WARNING, s.messageSeverity)
        assertEquals(0L, manager.modelFile(spec).length())

        c.download(spec.id)
        waitFor("续传应完成并被校验为 READY", timeoutMs = 12_000) { state(spec.id).status == ModelStatus.READY }
        shadowOf(Looper.getMainLooper()).idle()

        val ranges = server.rangeHeaders.toList()
        assertTrue("续传应发送 Range 请求，实际=$ranges", ranges.any { it.matches(Regex("bytes=\\d+-")) && it != "bytes=0-" })
        val resumeRange = ranges.last { it.startsWith("bytes=") }.removePrefix("bytes=").removeSuffix("-").toLong()
        assertTrue("续传起点应接近暂停时的 .part 长度 $partLen，实际=$resumeRange", resumeRange in partLen..(partLen + 16 * 1024))
        assertEquals(true, state(spec.id).verified)
        assertFalse(manager.partFile(spec).exists())
    }

    @Test
    fun cancelDownloadDeletesUnfinishedCacheAndLeavesNoModel() {
        val payload = ByteArray(400_000) { (it % 239).toByte() }
        val server = newServer(payload).apply {
            chunkSize = 16 * 1024
            chunkDelayMs = 40
        }
        val spec = testSpec("cancel-dl", "cancel-dl.gguf", payload, listOf(server.url("/model.gguf")))
        val c = newController(listOf(spec))

        c.download(spec.id)
        waitFor("等待开始写入", timeoutMs = 8_000) {
            val s = state(spec.id)
            s.downloading && (s.progress?.downloaded ?: 0L) > 0L
        }
        c.cancelDownload(spec.id)
        waitFor("取消后应回到未下载且清掉 .part", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.downloading && s.status == ModelStatus.NOT_DOWNLOADED && !manager.partFile(spec).exists()
        }
        val s = state(spec.id)
        assertTrue(s.message.contains("已取消"))
        assertEquals(ModelMessageSeverity.NEUTRAL, s.messageSeverity)
        assertFalse(manager.modelFile(spec).exists())
    }

    @Test
    fun networkFailureKeepsPartReportsErrorAndRetrySucceedsWithRange() {
        val payload = ByteArray(300_000) { ((it * 3) % 241).toByte() }
        val server = newServer(payload).apply { dropAfter = 120_000 }
        val spec = testSpec("retry-dl", "retry-dl.gguf", payload, listOf(server.url("/model.gguf")))
        val c = newController(listOf(spec))

        c.download(spec.id)
        waitFor("断流应进入失败提示并保留断点", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.downloading && s.message.contains("下载/更新失败")
        }
        val failed = state(spec.id)
        assertEquals(ModelMessageSeverity.DANGER, failed.messageSeverity)
        assertEquals(ModelStatus.PARTIAL, failed.status)
        val part = manager.partFile(spec)
        assertTrue("断点文件应存在，实际长度=${part.takeIf { it.exists() }?.length()}", part.isFile && part.length() > 0)
        assertEquals(0L, manager.modelFile(spec).length())
        assertTrue(failed.message.contains("断点已保留"))

        server.dropAfter = -1
        c.retryDownload(spec.id)
        waitFor("重试应续传成功", timeoutMs = 12_000) { state(spec.id).status == ModelStatus.READY }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("重试应从断点 Range 续传", server.rangeHeaders.any { it.matches(Regex("bytes=[1-9]\\d*-")) })
        assertTrue(state(spec.id).verified == true)
    }

    @Test
    fun sha256MismatchFailsAndDiscardsCorruptCache() {
        val payload = ByteArray(100_000) { (it % 233).toByte() }
        val server = newServer(payload).apply { corruptLastByte = true }
        val spec = testSpec("bad-hash", "bad-hash.gguf", payload, listOf(server.url("/model.gguf")))
        val c = newController(listOf(spec))

        c.download(spec.id)
        waitFor("SHA-256 不匹配应进入失败状态", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.downloading && (s.message.contains("SHA-256 校验失败") || s.status == ModelStatus.CORRUPT)
        }
        val s = state(spec.id)
        assertEquals(ModelStatus.NOT_DOWNLOADED, s.status)
        assertFalse(manager.modelFile(spec).exists())
        assertFalse("校验失败后损坏缓存应被丢弃", manager.partFile(spec).exists())
        assertFalse(s.verified == true)
        assertEquals(ModelMessageSeverity.DANGER, s.messageSeverity)
    }

    @Test
    fun multiSourceFallsBackToSecondUrl() {
        val payload = ByteArray(150_000) { (it % 229).toByte() }
        val badPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val server = newServer(payload)
        val spec = testSpec(
            "fallback",
            "fallback.gguf",
            payload,
            listOf("http://127.0.0.1:$badPort/unreachable.gguf", server.url("/model.gguf")),
        )
        val c = newController(listOf(spec))

        c.download(spec.id)
        waitFor("主源失败应自动切到第二源完成下载", timeoutMs = 12_000) { state(spec.id).status == ModelStatus.READY }
        assertEquals(true, state(spec.id).verified)
        assertTrue(server.requestCount.get() >= 1)
    }

    @Test
    fun verifyDetectsCorruptionThenDeleteRemovesAllFiles() {
        val payload = ByteArray(60_000) { (it % 211).toByte() }
        val server = newServer(payload)
        val spec = testSpec("verify-del", "verify-del.gguf", payload, listOf(server.url("/model.gguf")))
        val c = newController(listOf(spec))
        c.download(spec.id)
        waitFor("先下载就绪") { state(spec.id).status == ModelStatus.READY }

        c.verifySha(spec.id)
        waitFor("重新计算 SHA-256 应通过", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.verifyBusy && s.verifyNote.contains("重新校验通过")
        }
        assertEquals(true, state(spec.id).verified)

        val model = manager.modelFile(spec)
        val corrupted = payload.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0x5A).toByte() }
        model.writeBytes(corrupted)
        c.verifySha(spec.id)
        waitFor("篡改文件后重新校验应失败", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.verifyBusy && s.verifyNote.contains("校验失败")
        }
        assertEquals(false, state(spec.id).verified)

        assertTrue(c.deleteModel(spec.id))
        waitFor("删除后状态应回到未下载") { state(spec.id).status == ModelStatus.NOT_DOWNLOADED }
        assertFalse(manager.modelFile(spec).exists())
        assertFalse(manager.partFile(spec).exists())
        assertFalse(File(app.filesDir, "llm-models/${spec.id}.meta").exists())
        assertTrue(c.ui.noticeText?.contains("已删除") == true)
    }

    @Test
    fun loadProbeUnloadAndDeleteProtectionUseRealStateMachine() {
        val payload = ByteArray(40_000) { (it % 197).toByte() }
        val probeStarted = CompletableDeferred<Unit>()
        val probe = ModelLoadProbe { _, isCancelled ->
            probeStarted.complete(Unit)
            while (!isCancelled()) delay(5)
            throw CancellationException("stopped")
        }
        val spec = testSpec("state-model", "state-model.gguf", payload, listOf("http://127.0.0.1:1/x"))
        makeReady(spec, payload)
        val c = newController(listOf(spec), loadProbe = probe)

        val initial = state(spec.id)
        assertTrue(initial.status == ModelStatus.READY)
        assertTrue(initial.verified == true)
        assertFalse(initial.loaded)
        assertFalse(initial.inferencing)
        assertTrue(initial.participation == null)

        c.loadVerify(spec.id)
        waitFor("加载任务应进入 busy 状态") { state(spec.id).loadBusy }
        waitFor("假 probe 应已开始") { probeStarted.isCompleted }
        assertTrue(state(spec.id).loadNote.contains("正在真实加载"))

        val deleteWhileRunning = c.deleteModel(spec.id)
        assertFalse("加载/推理活跃时禁止删除", deleteWhileRunning)
        assertTrue(c.ui.noticeText?.contains("无法删除") == true)
        assertTrue(manager.modelFile(spec).exists())

        assertTrue("unload 应取消本地加载任务", c.unload(spec.id))
        waitFor("卸载后 loadBusy 归零且留下真实卸载说明", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.loadBusy && s.loadNote.contains("已卸载/停止")
        }
        assertFalse(state(spec.id).loaded)
        assertFalse(state(spec.id).inferencing)

        assertTrue("停止后应可删除", c.deleteModel(spec.id))
        assertFalse(manager.modelFile(spec).exists())
    }

    @Test
    fun realLoadProbeErrorsAreReportedNotHidden() {
        val payload = ByteArray(10_000) { 1 }
        val spec = testSpec("probe-fail", "probe-fail.gguf", payload, listOf("http://127.0.0.1:1/x"))
        makeReady(spec, payload)
        val c = newController(listOf(spec), loadProbe = { _, _ -> throw IllegalStateException("模型文件格式不受支持") })
        c.loadVerify(spec.id)
        waitFor("加载异常应被记录", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.loadBusy && s.loadNote.contains("加载失败：模型文件格式不受支持")
        }
        assertFalse(state(spec.id).loaded)
        assertFalse(state(spec.id).inferencing)
    }

    @Test
    fun benchmarkRunsThroughInjectedRealRunnerAndPersistsRecord() {
        val payload = ByteArray(20_000) { (it % 193).toByte() }
        val spec = testSpec("bench", "bench.gguf", payload, listOf("http://127.0.0.1:1/x"))
        makeReady(spec, payload)
        val runner = ModelBenchmarkRunner { s, onProgress, isCancelled ->
            onProgress("正在运行小样本实测（两道真实固定题）…")
            assertFalse(isCancelled())
            LlmTestRecord(
                modelId = s.id,
                modelName = s.displayName,
                termPass = true,
                dataPass = false,
                guardWarnings = 1,
                avgMs = 1234,
                tokensPerSec = 9.5,
                peakRssMb = 256,
                excerpt = "测试记录摘要",
                timestamp = 1_700_000_000_000L,
            )
        }
        val c = newController(listOf(spec), benchmarkRunner = runner)
        c.runBenchmark(spec.id)
        waitFor("实测应完成并展示记录", timeoutMs = 8_000) {
            val s = state(spec.id)
            !s.benchmarkBusy && s.benchmark != null && s.benchmarkNote.contains("实测完成")
        }
        val s = state(spec.id)
        assertEquals(256L, s.peakRssMb)
        assertTrue(s.benchmarkNote.contains("约束器警告 1 次"))
        assertTrue(settings.lastLlmBenchmarkJson?.contains("\"modelId\":\"${spec.id}\"") == true)
        assertTrue(s.benchmarkNote.contains("平均 1234ms"))
        assertEquals(false, s.benchmark!!.dataPass)
    }

    @Test
    fun collaborationParticipationUsesActualProStoreOpinionsOnly() {
        val specs = ModelCatalog.models
        val c = newController(specs)
        assertTrue(state(ModelCatalog.QWEN_ID).participation == null)
        assertTrue(c.ui.resultSummary.contains("尚无真实分析结果"))

        val tactical = ThreatDetector.analyze(15, 15, emptyList(), GameState.BLACK)
        ProStore.result = ProAnalysisResult(
            id = 1L,
            cols = 15,
            rows = 15,
            analyzingColor = GameState.BLACK,
            tier = AnalysisTier.HIGH,
            createdAt = 1_700_000_000_000L,
            candidates = emptyList(),
            engineOpinions = emptyList(),
            divergence = false,
            divergenceNote = "",
            verificationNotes = emptyList(),
            threats = tactical,
            advantageColor = null,
            advantageText = "",
            evalText = null,
            winRate = null,
            llmOpinions = listOf(
                LlmOpinion(role = "主力", modelId = ModelCatalog.QWEN_ID, modelName = "Qwen2.5-1.5B-Instruct", available = true, text = "ok", elapsedMs = 1000, tokensPerSec = 10.0),
                LlmOpinion(role = "独立审查", modelId = ModelCatalog.DEEPSEEK_ID, modelName = "DeepSeek-R1-Distill-Qwen-1.5B", available = false, error = "未调用"),
            ),
            stageNotes = emptyList(),
            elapsedMsTotal = 2000,
            resourceNote = "",
            partial = false,
            cancelled = false,
        )
        c.refresh()
        val qwen = state(ModelCatalog.QWEN_ID)
        val deepseek = state(ModelCatalog.DEEPSEEK_ID)
        val mini = state(ModelCatalog.MINICPM_ID)
        assertTrue(qwen.participation?.participated == true)
        assertTrue(qwen.participation!!.text.contains("本次分析已参与（${AnalysisTier.HIGH.label}）"))
        assertTrue(deepseek.participation?.participated == false)
        assertTrue(deepseek.participation!!.text.contains("本次分析未参与：未调用"))
        assertTrue(mini.participation?.participated == false)
        assertTrue(mini.participation!!.text.contains("未调用"))
        assertTrue(c.ui.resultParticipants.contains("Qwen2.5-1.5B-Instruct"))
        assertFalse(c.ui.resultParticipants.contains("DeepSeek-R1-Distill-Qwen-1.5B"))
        assertTrue(c.ui.resultSummary.contains("Qwen2.5-1.5B-Instruct"))

        // 切盘/清空后 ProStore.result 被清空时，不得继续显示旧的“已参与”。
        ProStore.result = null
        c.refresh()
        assertTrue(state(ModelCatalog.QWEN_ID).participation == null)
        assertTrue(c.ui.resultSummary.contains("尚无真实分析结果"))
    }

    @Test
    fun toggleEnabledReflectsAutomaticAndManualResourceModes() {
        val spec = testSpec("toggle", "toggle.gguf", ByteArray(1024), listOf("http://127.0.0.1:1/x"))
        val c = newController(listOf(spec))
        assertTrue(settings.autoResourceMode)
        c.toggleEnabled(spec.id)
        assertTrue("自动模式下不可单独停用", settings.isModelEnabled(spec.id))
        assertTrue(c.ui.noticeText?.contains("自动资源模式") == true)

        settings.autoResourceMode = false
        c.refresh()
        c.toggleEnabled(spec.id)
        assertFalse(settings.isModelEnabled(spec.id))
        assertFalse(state(spec.id).enabled)
        c.toggleEnabled(spec.id)
        assertTrue(settings.isModelEnabled(spec.id))
        assertTrue(state(spec.id).enabled)
    }

    @Test
    fun failedUpdateKeepsOldVerifiedModelIntact() {
        val oldPayload = ByteArray(50_000) { (it % 181).toByte() }
        val oldSpec = testSpec("keep-old", "keep-old.gguf", oldPayload, listOf("http://127.0.0.1:1/x"), version = "v-old")
        makeReady(oldSpec, oldPayload)
        assertEquals(ModelStatus.READY, manager.status(oldSpec))

        val newPayload = ByteArray(60_000) { (it % 179).toByte() }
        val server = newServer(newPayload).apply { dropAfter = 20_000 }
        val newSpec = oldSpec.copy(
            sizeBytes = newPayload.size.toLong(),
            sha256 = sha256(newPayload),
            version = "v-new",
            downloadUrls = listOf(server.url("/new.gguf")),
        )
        val c = newController(listOf(newSpec))
        c.refresh()
        // 更新下载失败，旧模型文件字节保持不变；旧 spec 仍可判为 READY。
        c.download(newSpec.id)
        waitFor("更新失败应提示错误", timeoutMs = 8_000) {
            val s = state(newSpec.id)
            !s.downloading && s.message.contains("下载/更新失败")
        }
        assertEquals(ModelStatus.READY, manager.status(oldSpec))
        assertTrue(manager.modelFile(oldSpec).readBytes().contentEquals(oldPayload))
        assertTrue(manager.partFile(newSpec).isFile && manager.partFile(newSpec).length() > 0)
        assertEquals(ModelStatus.CORRUPT, manager.status(newSpec))
        assertFalse(state(newSpec.id).verified == true)
    }

    // ---------------------------------------------------------------- 回环 HTTP 测试服务器

    private class TinyHttpServer(private val payload: ByteArray) {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        val port: Int = server.localPort
        val requestCount = AtomicInteger(0)
        val rangeHeaders = CopyOnWriteArrayList<String>()

        @Volatile var chunkSize: Int = 64 * 1024
        @Volatile var chunkDelayMs: Long = 0
        @Volatile var dropAfter: Int = -1
        @Volatile var corruptLastByte: Boolean = false

        private val acceptThread = thread(isDaemon = true, name = "m4-http-accept-$port") {
            while (running.get()) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true, name = "m4-http-conn-$port") { runCatching { handle(socket) } }
            }
        }

        fun url(path: String): String = "http://127.0.0.1:$port$path"

        private fun handle(socket: Socket) {
            socket.use { s ->
                s.soTimeout = 10_000
                val input = s.getInputStream()
                val output = s.getOutputStream()
                val head = StringBuilder()
                var last4 = 0
                while (true) {
                    val b = input.read()
                    if (b < 0) return
                    head.append(b.toChar())
                    last4 = (last4 shl 8) or b
                    if (last4 == 0x0D0A0D0A) break
                    if (head.length > 8192) return
                }
                requestCount.incrementAndGet()
                val lines = head.toString().split("\r\n")
                val rangeLine = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                val rangeHeader = rangeLine?.substringAfter(":")?.trim().orEmpty()
                if (rangeHeader.isNotEmpty()) rangeHeaders.add(rangeHeader)
                val total = payload.size
                val start = Regex("bytes=(\\d+)-").find(rangeHeader)?.groupValues?.get(1)?.toLong()?.toInt()?.coerceIn(0, total) ?: 0
                val body = payload.copyOfRange(start, total)
                if (corruptLastByte && body.isNotEmpty()) body[body.lastIndex] = (body.last().toInt() xor 0x5A).toByte()
                val status = if (start > 0) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
                val headers = buildString {
                    append(status).append("\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append("Content-Length: ").append(body.size).append("\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    if (start > 0) append("Content-Range: bytes $start-${total - 1}/$total\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headers.toByteArray(Charsets.US_ASCII))
                output.flush()
                val limit = if (dropAfter >= 0) minOf(dropAfter, body.size) else body.size
                var offset = 0
                try {
                    while (offset < limit) {
                        val n = minOf(chunkSize.coerceAtLeast(1), limit - offset)
                        output.write(body, offset, n)
                        output.flush()
                        offset += n
                        if (chunkDelayMs > 0) Thread.sleep(chunkDelayMs)
                    }
                } catch (_: Exception) {
                    // 客户端暂停/取消会断开连接，正常退出。
                }
            }
        }

        fun stop() {
            running.set(false)
            runCatching { server.close() }
        }
    }

    companion object {
        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}