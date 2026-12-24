package com.papergomoku.v3.models

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.ModelDownloadProgress
import com.papergomoku.llm.ModelRuntime
import com.papergomoku.llm.ModelStatus
import com.papergomoku.service.LlmBenchmarkRunner
import com.papergomoku.service.LlmBenchmarkStore
import com.papergomoku.service.LlmTestRecord
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class ModelMessageSeverity { INFO, SUCCESS, WARNING, DANGER, NEUTRAL }

private enum class DownloadStopMode { PAUSE, CANCEL }

data class ModelLoadRecord(
    val elapsedMs: Long,
    val peakRssMb: Long?,
    val tokensPerSec: Double?,
    val outputPreview: String,
    val createdAt: Long,
)

data class ModelLoadObservation(
    val elapsedMs: Long,
    val peakRssMb: Long?,
    val tokensPerSec: Double?,
    val outputPreview: String,
)

data class ModelParticipation(
    val participated: Boolean,
    val text: String,
)

/** 真实加载验证：调用现有 LlamaCli 启动一次极短的真实推理，取得进程耗时与 /proc 峰值 RSS。 */
fun interface ModelLoadProbe {
    suspend fun probe(spec: LocalModelSpec, isCancelled: () -> Boolean): ModelLoadObservation
}

class RealModelLoadProbe(private val llm: LlamaCli) : ModelLoadProbe {
    override suspend fun probe(spec: LocalModelSpec, isCancelled: () -> Boolean): ModelLoadObservation {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val run = llm.generate(
            spec = spec,
            system = "你是本地模型加载验证助手，只回复：就绪",
            prompt = "请回复：就绪",
            maxTokens = 5,
            timeoutMs = 90_000L,
            threads = threads,
            isCancelled = isCancelled,
        )
        return ModelLoadObservation(
            elapsedMs = run.elapsedMs,
            peakRssMb = run.peakRssMb,
            tokensPerSec = run.generationTps,
            outputPreview = run.text.replace('\n', ' ').trim().take(40),
        )
    }
}

/** 小样本实测：复用 V2 LlmBenchmarkRunner 的两道真实题与评分。 */
fun interface ModelBenchmarkRunner {
    suspend fun run(
        spec: LocalModelSpec,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): LlmTestRecord
}

class RealModelBenchmarkRunner(
    private val llm: LlamaCli,
    private val manager: ModelDownloadManager,
) : ModelBenchmarkRunner {
    override suspend fun run(
        spec: LocalModelSpec,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): LlmTestRecord = LlmBenchmarkRunner(llm, manager).test(
        spec = spec,
        threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
        onProgress = onProgress,
        isCancelled = isCancelled,
    )
}

data class ModelCardState(
    val spec: LocalModelSpec,
    val status: ModelStatus,
    val downloading: Boolean,
    val progress: ModelDownloadProgress?,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val message: String,
    val messageSeverity: ModelMessageSeverity,
    val verified: Boolean?,
    val verifyBusy: Boolean,
    val verifyNote: String,
    val loadBusy: Boolean,
    val loaded: Boolean,
    val inferencing: Boolean,
    val loadRecord: ModelLoadRecord?,
    val loadNote: String,
    val benchmarkBusy: Boolean,
    val benchmark: LlmTestRecord?,
    val benchmarkNote: String,
    val participation: ModelParticipation?,
    val lastInference: Triple<Long, Long, Double?>?,
    val enabled: Boolean,
    val autoResourceMode: Boolean,
) {
    val peakRssMb: Long? get() = loadRecord?.peakRssMb ?: benchmark?.peakRssMb
    val isRunningProcess: Boolean get() = loaded || loadBusy || benchmarkBusy
}

data class ModelsUiState(
    val rev: Int = 0,
    val models: List<ModelCardState> = emptyList(),
    val installedCount: Int = 0,
    val loadedCount: Int = 0,
    val inferencingCount: Int = 0,
    val resultTier: String? = null,
    val resultCreatedAt: Long? = null,
    val resultCancelled: Boolean = false,
    val resultParticipants: List<String> = emptyList(),
    val resultSummary: String = "尚无真实分析结果；不显示任何“已参与”状态。",
    val resultMatchesCoach: Boolean = false,
    val noticeText: String? = null,
    val noticeSeq: Int = 0,
)

/**
 * M4 模型页状态与真实业务编排。
 *
 * 严格复用 V2 的 ModelDownloadManager（下载/暂停/续传/校验/删除）、LlamaCli（真实进程加载与推理）、
 * LlmBenchmarkRunner/LlmBenchmarkStore（两道真实题实测）与 ProSettings（模型启用开关）。
 * 不修改模型文件、量化参数或推理参数；不产生假进度、假加载、假内存或假参与状态。
 */
class ModelsController(
    context: Context,
    private val scope: CoroutineScope,
    val specs: List<LocalModelSpec> = ModelCatalog.models,
    private val manager: ModelDownloadManager = ModelDownloadManager(context),
    private val settings: ProSettings = ProSettings(context),
    private val llm: LlamaCli = llmFactory(context),
    private val loadProbe: ModelLoadProbe = RealModelLoadProbe(llm),
    private val benchmarkRunner: ModelBenchmarkRunner = RealModelBenchmarkRunner(llm, manager),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val specById: Map<String, LocalModelSpec> = specs.associateBy { it.id }

    private val progressMap = ConcurrentHashMap<String, ModelDownloadProgress>()
    private val downloadMessages = ConcurrentHashMap<String, String>()
    private val downloadSeverities = ConcurrentHashMap<String, ModelMessageSeverity>()
    private val verifyBusyIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val verifyPassed = ConcurrentHashMap<String, Boolean>()
    private val verifyNotes = ConcurrentHashMap<String, String>()
    private val loadRecords = ConcurrentHashMap<String, ModelLoadRecord>()
    private val loadNotes = ConcurrentHashMap<String, String>()
    private val benchmarkRecords = ConcurrentHashMap<String, LlmTestRecord>()
    private val benchmarkNotes = ConcurrentHashMap<String, String>()

    private val downloadJobs = HashMap<String, Job>()
    private val downloadFlags = HashMap<String, AtomicBoolean>()
    private val downloadStopModes = HashMap<String, DownloadStopMode>()
    private val verifyJobs = HashMap<String, Job>()
    private val loadJobs = HashMap<String, Job>()
    private val loadFlags = HashMap<String, AtomicBoolean>()
    private val benchmarkJobs = HashMap<String, Job>()
    private val benchmarkFlags = HashMap<String, AtomicBoolean>()

    private val dbBench = runCatching { LlmBenchmarkStore.load(settings).associateBy { it.modelId } }.getOrDefault(emptyMap())
        .toMutableMap()

    private var noticeText: String? = null
    private var noticeSeq = 0
    private var uiRev = 0
    private var destroyed = false
    private val runtimeListener: () -> Unit = {
        if (!destroyed) mainHandler.post { publish() }
    }

    init {
        ModelRuntime.addListener(runtimeListener)
    }

    var ui by mutableStateOf(buildUi())
        private set

    fun spec(id: String): LocalModelSpec? = specById[id]

    fun modelState(id: String): ModelCardState? = ui.models.firstOrNull { it.spec.id == id }

    fun dispose() {
        destroyed = true
        ModelRuntime.removeListener(runtimeListener)
        downloadFlags.values.forEach { it.set(true) }
        loadFlags.values.forEach { it.set(true) }
        benchmarkFlags.values.forEach { it.set(true) }
        downloadJobs.values.forEach { it.cancel() }
        verifyJobs.values.forEach { it.cancel() }
        loadJobs.values.forEach { it.cancel() }
        benchmarkJobs.values.forEach { it.cancel() }
    }

    /** 读取磁盘状态、ProStore 分析参与情况与运行时登记表；不产生任何假状态。 */
    fun refresh() {
        publish()
    }

    /** 设置页清除实测记录后重新读取持久化记录，避免页面保留已删除的内存缓存。 */
    fun reloadBenchmarkRecords() {
        benchmarkRecords.clear()
        dbBench.clear()
        dbBench.putAll(
            runCatching { LlmBenchmarkStore.load(settings) }
                .getOrDefault(emptyList())
                .associateBy { it.modelId }
        )
        publish()
    }

    // ------------------------------------------------------------------ 下载

    fun download(specId: String) {
        val spec = specById[specId] ?: return
        if (downloadJobs[specId]?.isActive == true) return
        val flag = AtomicBoolean(false)
        downloadFlags[specId] = flag
        downloadStopModes.remove(specId)
        progressMap.remove(specId)
        downloadMessages[specId] = "正在连接下载源（优先 HuggingFace，失败自动切 hf-mirror）…"
        downloadSeverities[specId] = ModelMessageSeverity.INFO
        publish()
        val job = scope.launch {
            val self = coroutineContext[Job]
            try {
                withContext(ioDispatcher) {
                    manager.download(
                        spec = spec,
                        onProgress = { p ->
                            progressMap[specId] = p
                            mainHandler.post {
                                if (!destroyed && downloadJobs[specId] === self) {
                                    downloadMessages[specId] =
                                        "${p.percent}% · ${ModelDownloadManager.formatMb(p.downloaded)} / " +
                                            "${ModelDownloadManager.formatMb(p.total)}" +
                                            if (p.speedBytesPerSec > 0) " · ${ModelDownloadManager.formatMb(p.speedBytesPerSec)}/s" else "" +
                                            if (p.etaSeconds > 0) " · 约剩 ${p.etaSeconds}s" else ""
                                    publish()
                                }
                            }
                        },
                        isCancelled = { flag.get() || self?.isActive != true },
                    )
                }
                if (manager.status(spec) == ModelStatus.READY) {
                    progressMap.remove(specId)
                    verifyPassed[specId] = true
                    verifyNotes.remove(specId)
                    downloadMessages[specId] = "已下载并通过 SHA-256 校验，可离线使用"
                    downloadSeverities[specId] = ModelMessageSeverity.SUCCESS
                } else {
                    downloadMessages[specId] = "下载结束但模型文件未通过完整性检查，请重试"
                    downloadSeverities[specId] = ModelMessageSeverity.DANGER
                }
            } catch (e: CancellationException) {
                val mode = downloadStopModes.remove(specId)
                progressMap.remove(specId)
                if (mode == DownloadStopMode.CANCEL) {
                    if (manager.status(spec) != ModelStatus.READY) manager.deletePartial(spec)
                    downloadMessages[specId] = "已取消下载，未完成缓存已清除"
                    downloadSeverities[specId] = ModelMessageSeverity.NEUTRAL
                } else {
                    val part = manager.partsDescription(spec)
                    downloadMessages[specId] =
                        if (part.isNotBlank()) "已暂停：$part，可继续下载" else "已暂停：已保留断点，可继续下载"
                    downloadSeverities[specId] = ModelMessageSeverity.WARNING
                }
            } catch (e: Exception) {
                progressMap.remove(specId)
                val part = manager.partFile(spec)
                val kept = part.isFile && part.length() > 0
                downloadMessages[specId] =
                    "下载/更新失败：${e.message ?: "网络连接失败"}" +
                        if (kept) "（断点已保留，可重试）" else "（无可用断点，可重试或切换网络）"
                downloadSeverities[specId] = ModelMessageSeverity.DANGER
            } finally {
                if (downloadJobs[specId] === self) {
                    downloadJobs.remove(specId)
                    downloadFlags.remove(specId)
                    downloadStopModes.remove(specId)
                    publish()
                }
            }
        }
        downloadJobs[specId] = job
        publish()
    }

    fun pauseDownload(specId: String) {
        val job = downloadJobs[specId]
        if (job?.isActive != true) return
        downloadStopModes[specId] = DownloadStopMode.PAUSE
        downloadFlags[specId]?.set(true)
        downloadMessages[specId] = "正在暂停（保留 .part 断点）…"
        downloadSeverities[specId] = ModelMessageSeverity.WARNING
        job.cancel()
        publish()
    }

    fun cancelDownload(specId: String) {
        val spec = specById[specId] ?: return
        val job = downloadJobs[specId]
        if (job?.isActive == true) {
            downloadStopModes[specId] = DownloadStopMode.CANCEL
            downloadFlags[specId]?.set(true)
            downloadMessages[specId] = "正在取消下载并清除未完成缓存…"
            downloadSeverities[specId] = ModelMessageSeverity.WARNING
            job.cancel()
            publish()
        } else {
            manager.deletePartial(spec)
            progressMap.remove(specId)
            downloadMessages[specId] = "已取消下载，未完成缓存已清除"
            downloadSeverities[specId] = ModelMessageSeverity.NEUTRAL
            publish()
        }
    }

    fun retryDownload(specId: String) {
        download(specId)
    }

    // ------------------------------------------------------------------ 校验与删除

    fun verifySha(specId: String) {
        val spec = specById[specId] ?: return
        if (verifyJobs[specId]?.isActive == true) return
        val status = manager.status(spec)
        if (status == ModelStatus.NOT_DOWNLOADED) {
            verifyNotes[specId] = "尚未下载模型，无法校验 SHA-256"
            verifyPassed.remove(specId)
            publish()
            return
        }
        verifyBusyIds.add(specId)
        verifyNotes[specId] = "正在重新计算完整 SHA-256（大文件可能需要数秒）…"
        publish()
        val job = scope.launch {
            val ok = withContext(ioDispatcher) {
                runCatching { manager.verifyFull(spec) }.getOrDefault(false)
            }
            verifyBusyIds.remove(specId)
            verifyJobs.remove(specId)
            verifyPassed[specId] = ok
            verifyNotes[specId] = if (ok) "重新校验通过：SHA-256 与文件大小均匹配"
            else "SHA-256 或文件大小校验失败：文件损坏或版本不匹配，请删除后重新下载"
            publish()
        }
        verifyJobs[specId] = job
        publish()
    }

    /** 删除本地模型/下载缓存前，调用方必须已完成二次确认。 */
    fun deleteModel(specId: String): Boolean {
        val spec = specById[specId] ?: return false
        if (isActivelyRunning(specId)) {
            noticeText = "模型正在加载或推理，无法删除；请先停止推理/卸载后再试。"
            noticeSeq++
            publish()
            return false
        }
        downloadFlags[specId]?.set(true)
        downloadStopModes[specId] = DownloadStopMode.CANCEL
        downloadJobs.remove(specId)?.cancel()
        loadFlags[specId]?.set(true)
        loadJobs.remove(specId)?.cancel()
        benchmarkFlags[specId]?.set(true)
        benchmarkJobs.remove(specId)?.cancel()
        verifyJobs.remove(specId)?.cancel()
        manager.deleteModel(spec)
        progressMap.remove(specId)
        downloadMessages.remove(specId)
        downloadSeverities.remove(specId)
        verifyBusyIds.remove(specId)
        verifyPassed.remove(specId)
        verifyNotes.remove(specId)
        loadRecords.remove(specId)
        loadNotes.remove(specId)
        benchmarkRecords.remove(specId)
        benchmarkNotes.remove(specId)
        dbBench.remove(specId)
        downloadFlags.remove(specId)
        downloadStopModes.remove(specId)
        loadFlags.remove(specId)
        benchmarkFlags.remove(specId)
        noticeText = "已删除 ${spec.displayName} 的本地模型/缓存"
        noticeSeq++
        publish()
        return true
    }

    // ------------------------------------------------------------------ 加载、卸载与实测

    fun loadVerify(specId: String) {
        val spec = specById[specId] ?: return
        if (loadJobs[specId]?.isActive == true || benchmarkJobs[specId]?.isActive == true) return
        if (manager.status(spec) != ModelStatus.READY) {
            loadNotes[specId] = "模型未下载或未通过校验，无法加载"
            publish()
            return
        }
        if (!llm.binaryAvailable()) {
            loadNotes[specId] = "加载失败：本地推理组件 libllama-cli.so 缺失，请安装完整 APK"
            publish()
            return
        }
        val flag = AtomicBoolean(false)
        loadFlags[specId] = flag
        loadNotes[specId] = "正在真实加载模型（llama-cli 进程）并测量耗时与峰值内存…"
        publish()
        val job = scope.launch {
            val self = coroutineContext[Job]
            try {
                val obs = withContext(ioDispatcher) {
                    loadProbe.probe(spec) { flag.get() || self?.isActive != true }
                }
                loadRecords[specId] = ModelLoadRecord(
                    elapsedMs = obs.elapsedMs,
                    peakRssMb = obs.peakRssMb,
                    tokensPerSec = obs.tokensPerSec,
                    outputPreview = obs.outputPreview,
                    createdAt = System.currentTimeMillis(),
                )
                val rss = obs.peakRssMb?.let { "峰值 RSS ${it}MB" } ?: "峰值内存未取得"
                val tps = obs.tokensPerSec?.let { String.format(Locale.US, "%.1f tok/s", it) } ?: "速度未报告"
                loadNotes[specId] = "加载验证完成：${obs.elapsedMs}ms · $tps · $rss；llama-cli 进程已退出并释放内存"
            } catch (e: CancellationException) {
                loadNotes[specId] = "已卸载/停止：推理进程已终止，内存已释放"
            } catch (e: Exception) {
                loadNotes[specId] = "加载失败：${e.message ?: "未知错误"}"
            } finally {
                if (loadJobs[specId] === self) {
                    loadJobs.remove(specId)
                    loadFlags.remove(specId)
                    publish()
                }
            }
        }
        loadJobs[specId] = job
        publish()
    }

    fun unload(specId: String): Boolean {
        val localJobActive = loadJobs[specId]?.isActive == true || benchmarkJobs[specId]?.isActive == true
        if (!localJobActive) {
            return if (ModelRuntime.isActive(specId)) {
                val released = LlamaCli.closeResident(specId)
                if (released > 0) {
                    noticeText = "已释放问棋常驻模型；下次提问会重新加载。"
                    noticeSeq++
                    loadNotes[specId] = "常驻进程已关闭，权重内存已释放"
                    publish()
                    true
                } else {
                    noticeText = "该模型正在由分析页调用；请先在分析页停止分析，进程结束后会自动释放内存。"
                    noticeSeq++
                    publish()
                    false
                }
            } else {
                loadNotes[specId] = "当前没有活跃推理进程；llama-cli 按需启动，进程退出即释放内存"
                publish()
                false
            }
        }
        loadFlags[specId]?.set(true)
        loadJobs[specId]?.cancel()
        benchmarkFlags[specId]?.set(true)
        benchmarkJobs[specId]?.cancel()
        loadNotes[specId] = "正在停止推理并卸载模型…"
        publish()
        return true
    }

    fun runBenchmark(specId: String) {
        val spec = specById[specId] ?: return
        if (loadJobs[specId]?.isActive == true || benchmarkJobs[specId]?.isActive == true) return
        if (manager.status(spec) != ModelStatus.READY) {
            benchmarkNotes[specId] = "模型未下载或未通过校验，无法实测"
            publish()
            return
        }
        val flag = AtomicBoolean(false)
        benchmarkFlags[specId] = flag
        benchmarkNotes[specId] = "正在运行小样本实测（两道真实固定题）…"
        publish()
        val job = scope.launch {
            val self = coroutineContext[Job]
            try {
                val rec = withContext(ioDispatcher) {
                    benchmarkRunner.run(
                        spec = spec,
                        onProgress = { msg ->
                            mainHandler.post {
                                if (!destroyed && benchmarkJobs[specId] === self) {
                                    benchmarkNotes[specId] = msg
                                    publish()
                                }
                            }
                        },
                        isCancelled = { flag.get() || self?.isActive != true },
                    )
                }
                // 同一模型只保留最新一条实测记录；使用 V2 既有存储结构。
                val merged = dbBench.toMutableMap().apply { put(spec.id, rec) }.values.toList()
                LlmBenchmarkStore.save(settings, merged)
                dbBench[spec.id] = rec
                benchmarkRecords[specId] = rec
                benchmarkNotes[specId] = "实测完成：${rec.summaryLine()}"
            } catch (e: CancellationException) {
                benchmarkNotes[specId] = "实测已停止，未保存本次未完成结果"
            } catch (e: Exception) {
                benchmarkNotes[specId] = "实测失败：${e.message ?: "未知错误"}"
            } finally {
                if (benchmarkJobs[specId] === self) {
                    benchmarkJobs.remove(specId)
                    benchmarkFlags.remove(specId)
                    publish()
                }
            }
        }
        benchmarkJobs[specId] = job
        publish()
    }

    fun toggleEnabled(specId: String) {
        val spec = specById[specId] ?: return
        if (settings.autoResourceMode) {
            noticeText = "当前为自动资源模式：模型就绪且资源允许时按档位自动参与，关闭自动模式后才可单独启停。"
            noticeSeq++
            publish()
            return
        }
        val next = !settings.isModelEnabled(spec.id)
        settings.setModelEnabled(spec.id, next)
        noticeText = "${spec.displayName} 已${if (next) "启用" else "停用"}（手动资源模式）"
        noticeSeq++
        publish()
    }

    fun clearNotice() {
        noticeText = null
        publish()
    }

    // ------------------------------------------------------------------ 状态构建

    private fun isActivelyRunning(specId: String): Boolean =
        ModelRuntime.isActive(specId) || loadJobs[specId]?.isActive == true || benchmarkJobs[specId]?.isActive == true

    private fun publish() {
        if (destroyed) return
        uiRev++
        ui = buildUi()
    }

    private fun buildUi(): ModelsUiState {
        val result = ProStore.result
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val cards = specs.map { spec ->
            val id = spec.id
            val status = runCatching { manager.status(spec) }.getOrDefault(ModelStatus.NOT_DOWNLOADED)
            val downloading = downloadJobs[id]?.isActive == true
            val progress = if (downloading) progressMap[id] else null
            val downloadedBytes = when {
                progress != null -> progress.downloaded
                status == ModelStatus.READY -> manager.modelFile(spec).length().takeIf { it > 0 } ?: spec.sizeBytes
                status == ModelStatus.CORRUPT -> manager.modelFile(spec).length().coerceAtLeast(0)
                status == ModelStatus.PARTIAL -> manager.partFile(spec).length().coerceAtLeast(0)
                else -> 0L
            }
            val message = downloadMessages[id] ?: when (status) {
                ModelStatus.PARTIAL -> "已暂停/未完成：${manager.partsDescription(spec).ifBlank { "存在可续传缓存" }}，可继续下载"
                ModelStatus.CORRUPT -> "文件大小或校验记录不匹配，需重新下载（旧文件不用于推理）"
                ModelStatus.READY -> ""
                ModelStatus.NOT_DOWNLOADED -> ""
            }
            val severity = downloadSeverities[id] ?: when (status) {
                ModelStatus.PARTIAL -> ModelMessageSeverity.WARNING
                ModelStatus.CORRUPT -> ModelMessageSeverity.DANGER
                else -> ModelMessageSeverity.NEUTRAL
            }
            val verified = verifyPassed[id] ?: when (status) {
                ModelStatus.READY -> true
                ModelStatus.CORRUPT -> false
                else -> null
            }
            val loadBusy = loadJobs[id]?.isActive == true
            val benchmarkBusy = benchmarkJobs[id]?.isActive == true
            val runtimeActive = ModelRuntime.isActive(id)
            val loaded = runtimeActive
            val inferencing = runtimeActive
            val op = result?.llmOpinions?.firstOrNull { it.modelId == id }
            val participation = result?.let {
                if (op?.available == true) {
                    ModelParticipation(true, "本次分析已参与（${it.tier.label}${if (it.cancelled) " · 已停止" else ""}）")
                } else {
                    ModelParticipation(false, "本次分析未参与：${op?.error?.ifBlank { "未返回模型意见" } ?: "未调用"}")
                }
            }
            ModelCardState(
                spec = spec,
                status = status,
                downloading = downloading,
                progress = progress,
                downloadedBytes = downloadedBytes,
                totalBytes = if (progress != null && progress.total > 0) progress.total else spec.sizeBytes,
                message = message,
                messageSeverity = severity,
                verified = verified,
                verifyBusy = verifyBusyIds.contains(id),
                verifyNote = verifyNotes[id] ?: "",
                loadBusy = loadBusy,
                loaded = loaded,
                inferencing = inferencing,
                loadRecord = loadRecords[id],
                loadNote = loadNotes[id] ?: "",
                benchmarkBusy = benchmarkBusy,
                benchmark = benchmarkRecords[id] ?: dbBench[id],
                benchmarkNote = benchmarkNotes[id] ?: "",
                participation = participation,
                lastInference = manager.lastInference(id),
                enabled = settings.isModelEnabled(id),
                autoResourceMode = settings.autoResourceMode,
            )
        }
        val participants = result?.llmOpinions?.filter { it.available }?.map { it.modelName } ?: emptyList()
        val resultSummary = when {
            result == null -> "尚无真实分析结果；不显示任何“已参与”状态。"
            result.llmOpinions.isEmpty() -> "本次分析（${result.tier.label}）未包含语言模型阶段。"
            participants.isEmpty() -> "本次分析（${result.tier.label}${if (result.cancelled) " · 已停止" else ""}）没有语言模型实际参与。"
            else -> "本次分析（${result.tier.label}${if (result.cancelled) " · 已停止" else ""} · ${fmt.format(Date(result.createdAt))}）实际参与：${participants.joinToString("、")}"
        }
        return ModelsUiState(
            rev = uiRev,
            models = cards,
            installedCount = cards.count { it.status == ModelStatus.READY },
            loadedCount = cards.count { it.loaded },
            inferencingCount = cards.count { it.inferencing },
            resultTier = result?.tier?.label,
            resultCreatedAt = result?.createdAt,
            resultCancelled = result?.cancelled == true,
            resultParticipants = participants,
            resultSummary = resultSummary,
            resultMatchesCoach = ProStore.coach != null,
            noticeText = noticeText,
            noticeSeq = noticeSeq,
        )
    }

    companion object {
        /** 测试可替换宿主 x64 的 llamacli 或二进制路径；正式运行使用 APK 内置库。 */
        @Volatile
        var llmFactory: (Context) -> LlamaCli = { ctx -> LlamaCli(ctx) }

        fun resetFactoryForTest() {
            llmFactory = { ctx -> LlamaCli(ctx) }
        }
    }
}