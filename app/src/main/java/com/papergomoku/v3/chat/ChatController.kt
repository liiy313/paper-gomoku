package com.papergomoku.v3.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.papergomoku.engine.Recommendation
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LocalInferenceCoordinator
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 可注入的真实推理入口；正式实现直接启动 llama-cli 子进程，单元测试可注入记录器验证请求内容。 */
interface ChatGenerator {
    fun isAvailable(spec: LocalModelSpec): Boolean
    suspend fun generate(
        spec: LocalModelSpec,
        system: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long,
        threads: Int,
        isCancelled: () -> Boolean,
    ): LlamaCli.LlmRunResult
    fun cancelActive() {}
    fun close() {}
}

class LlamaChatGenerator(private val llm: LlamaCli) : ChatGenerator {
    override fun isAvailable(spec: LocalModelSpec): Boolean = llm.modelAvailable(spec)
    override suspend fun generate(
        spec: LocalModelSpec,
        system: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long,
        threads: Int,
        isCancelled: () -> Boolean,
    ): LlamaCli.LlmRunResult = llm.generate(
        spec = spec,
        system = system,
        prompt = prompt,
        maxTokens = maxTokens,
        timeoutMs = timeoutMs,
        threads = threads,
        isCancelled = isCancelled,
    )
    override fun cancelActive() = llm.cancelActive()
    override fun close() = llm.close()
}

/**
 * 本地 AI 聊天控制器：每次发送都是一次真实本地模型调用；不使用固定回复或假进度。
 * 棋力引擎优先：引擎一启动，正在运行的 llama-cli 子进程会在 100ms 轮询内被强制销毁并释放内存。
 */
class ChatController(
    context: Context,
    private val scope: CoroutineScope,
    private val generator: ChatGenerator = LlamaChatGenerator(
        LlamaCli(context.applicationContext, resident = true)
    ),
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("paper_gomoku_v3_chat", Context.MODE_PRIVATE),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    var ui by mutableStateOf(
        ChatUiState(commentaryFrequency = parseFrequency(prefs.getString(KEY_FREQ, CommentaryFrequency.OFF.name)))
    )
        private set

    private var activeToken = 0
    private var activeJob: Job? = null
    private var lastProactiveAt = 0L
    private var proactiveUsed = 0

    init {
        loadPersisted()
        refreshModels()
    }

    private fun parseFrequency(name: String?): CommentaryFrequency =
        CommentaryFrequency.entries.firstOrNull { it.name == name } ?: CommentaryFrequency.OFF

    fun refreshModels() {
        val ready = ModelCatalog.models.filter { runCatching { generator.isAvailable(it) }.getOrDefault(false) }.map { it.id }
        val persisted = prefs.getString(KEY_SELECTED_MODEL, null)
        val selected = ui.selectedModelId?.takeIf { it in ready }
            ?: persisted?.takeIf { it in ready }
            ?: ModelCatalog.QWEN_ID.takeIf { it in ready }
            ?: ready.firstOrNull()
        ui = ui.copy(readyModelIds = ready, selectedModelId = selected)
    }

    fun selectModel(id: String) {
        if (id in ui.readyModelIds && id != ui.selectedModelId) {
            if (ui.generating) stop()
            // 切换前释放旧模型的常驻进程，随后只保留新选中的一个模型。
            generator.close()
            prefs.edit().putString(KEY_SELECTED_MODEL, id).apply()
            ui = ui.copy(selectedModelId = id, error = null)
        }
    }

    fun updateInput(text: String) {
        ui = ui.copy(input = text, error = null)
    }

    fun setCommentaryFrequency(freq: CommentaryFrequency) {
        prefs.edit().putString(KEY_FREQ, freq.name).apply()
        ui = ui.copy(commentaryFrequency = freq)
    }

    fun resetProactiveBudget() {
        proactiveUsed = 0
        lastProactiveAt = 0L
    }

    fun clearConversation() {
        stop()
        ui = ui.copy(messages = emptyList(), error = null, status = "已清空对话")
        persistConversation()
    }

    fun stop() {
        activeToken++
        generator.cancelActive()
        activeJob?.cancel()
        activeJob = null
        ui = ui.copy(generating = false, status = "已停止本次聊天推理，模型进程随即释放")
    }

    fun send(
        question: String,
        state: GameState,
        tier: AnalysisTier,
        matchRecommendation: Recommendation? = null,
        analysisResult: ProAnalysisResult? = null,
    ) {
        if (ui.generating) return
        val q = question.trim()
        if (q.isEmpty()) {
            ui = ui.copy(error = "请输入想了解的棋局问题")
            return
        }
        refreshModels()
        val spec = ui.selectedModelId?.let { ModelCatalog.byId(it) }
        if (spec == null) {
            ui = ui.copy(error = "尚未下载并通过 SHA-256 校验任何本地语言模型；请先在「模型」页下载模型。")
            return
        }
        val prior = ui.messages
        val userMsg = ChatMessage(role = "user", text = q)
        ui = ui.copy(messages = prior + userMsg, input = "", error = null)
        persistConversation()
        if (ChatContextBuilder.classify(q, prior) == ChatQuestionKind.IDENTITY) {
            // 身份是确定事实，直接读取当前选中模型元数据，避免小模型编造或把问题转成棋局分析。
            val answer = "我是 ${spec.displayName}，${spec.family}，当前以 ${spec.quant} 在你的设备上离线运行。本次对话只使用你选择的这个模型。"
            ui = ui.copy(
                messages = (ui.messages + ChatMessage(
                    role = "assistant",
                    text = answer,
                    modelId = spec.id,
                    modelName = spec.displayName,
                    meta = "真实模型元数据 · 本地离线",
                )).takeLast(MAX_PERSISTED_MESSAGES),
                generating = false,
                status = "已读取真实模型元数据",
                error = null,
            )
            persistConversation()
            return
        }
        launchGeneration(spec, state, tier, matchRecommendation, analysisResult, prior, q, proactive = false)
    }

    /** 主动点评：仅在用户开启频率、模型就绪、没有引擎任务且满足冷却/每局上限时真实调用模型。 */
    fun onMovePlayed(state: GameState, tier: AnalysisTier, matchRecommendation: Recommendation? = null) {
        val freq = ui.commentaryFrequency
        if (freq == CommentaryFrequency.OFF || ui.generating) return
        if (LocalInferenceCoordinator.engineBusy) return
        val now = clock()
        if (proactiveUsed >= freq.maxPerGame) return
        if (lastProactiveAt != 0L && now - lastProactiveAt < freq.cooldownMs) return
        refreshModels()
        val spec = ui.selectedModelId?.let { ModelCatalog.byId(it) } ?: return
        if (state.history.size < 2) return
        lastProactiveAt = now
        proactiveUsed++
        val prior = ui.messages
        val intro = "请用 2 句话点评当前局面的一个关键点，并标明哪些是推测。"
        launchGeneration(spec, state, tier, matchRecommendation, null, prior, "请主动点评当前局面。", proactive = true, forcedIntro = intro)
    }

    private fun launchGeneration(
        spec: LocalModelSpec,
        state: GameState,
        tier: AnalysisTier,
        matchRecommendation: Recommendation?,
        analysisResult: ProAnalysisResult?,
        prior: List<ChatMessage>,
        question: String,
        proactive: Boolean,
        forcedIntro: String? = null,
    ) {
        val token = ++activeToken
        activeJob?.cancel()
        ui = ui.copy(generating = true, error = null, status = "正在由 ${spec.displayName} 本地推理…", engineTasks = LocalInferenceCoordinator.activeEngineTasks)
        activeJob = scope.launch {
            val idle = LocalInferenceCoordinator.awaitEngineIdle(900L) { token != activeToken }
            if (!idle) {
                if (token == activeToken) {
                    ui = ui.copy(
                        generating = false,
                        error = "棋力引擎正在使用本地算力（引擎优先），本次聊天未启动；请等引擎计算结束再试。",
                        status = "等待引擎释放资源",
                    )
                }
                return@launch
            }
            val ctx = ChatContextBuilder.build(
                state, tier, matchRecommendation, analysisResult, prior, question, forcedIntro, spec
            )
            // R1 Distill 的原生模板会先输出思考，再以 </think> 进入正式回答。
            // 192 token 在真机简单问候上也会于思考中段耗尽；仅提高 DeepSeek 的完成预算并约束无效长考。
            val baseTokens = (tier.maxLlmTokens.takeIf { it > 0 } ?: 96).coerceIn(64, 112)
            val isDeepSeek = spec.id == ModelCatalog.DEEPSEEK_ID
            val maxTokens = if (isDeepSeek) 512 else baseTokens
            val timeoutMs = if (isDeepSeek) 100_000L else 35_000L
            val system = if (isDeepSeek) {
                ctx.system + "\n简单问候与身份问题只需极短思考；无论思考长短，都必须在 </think> 后给出直接、简短的正式回答。"
            } else {
                ctx.system
            }
            try {
                val run = withContext(Dispatchers.IO) {
                    val ioCtx = coroutineContext
                    generator.generate(
                        spec = spec,
                        system = system,
                        prompt = ctx.prompt,
                        maxTokens = maxTokens,
                        timeoutMs = timeoutMs,
                        threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                        isCancelled = {
                            token != activeToken || !ioCtx.isActive || LocalInferenceCoordinator.engineBusy
                        },
                    )
                }
                if (token != activeToken) return@launch
                val sanitized = ChatOutputGuard.sanitize(run.text, ctx.groundedEvidence, ctx.kind)
                val metaParts = buildList {
                    add(spec.displayName)
                    add(String.format(Locale.US, "%.1fs", run.elapsedMs / 1000.0))
                    if (run.generationTps != null && run.generationTps > 0) add(LlamaCli.formatTps(run.generationTps))
                    run.peakRssMb?.let { add("峰值 ${it}MB") }
                    add("真实历史 ${ctx.includedHistoryCount} 条")
                    if (sanitized.removedSentences > 0) add("已隐藏 ${sanitized.removedSentences} 句无引擎依据内容")
                }
                val text = sanitized.text.ifBlank { "（本地模型未返回有效文本，未生成解释）" }
                ui = ui.copy(
                    messages = (ui.messages + ChatMessage(
                        role = "assistant",
                        text = text,
                        modelId = spec.id,
                        modelName = spec.displayName,
                        proactive = proactive,
                        meta = metaParts.joinToString(" · "),
                    )).takeLast(MAX_PERSISTED_MESSAGES),
                    generating = false,
                    status = if (proactive) "已完成主动点评" else "解释完成",
                    error = null,
                    engineTasks = LocalInferenceCoordinator.activeEngineTasks,
                )
                persistConversation()
            } catch (e: CancellationException) {
                if (token == activeToken) {
                    val byEngine = LocalInferenceCoordinator.engineBusy
                    ui = ui.copy(
                        generating = false,
                        status = if (byEngine) "棋力引擎需要资源，聊天推理已中止并释放模型进程" else "已停止本次聊天推理",
                        error = if (byEngine) "棋力引擎优先级更高，本次聊天推理已真实终止以释放内存；引擎任务结束后可重新提问。" else null,
                    )
                }
            } catch (e: Exception) {
                if (token == activeToken) {
                    ui = ui.copy(
                        generating = false,
                        status = "本地模型推理失败",
                        error = "本地模型推理失败：${e.message ?: "未知错误"}。未生成解释，也不会用固定文本代替。",
                    )
                }
            } finally {
                if (token == activeToken) activeJob = null
                refreshModels()
            }
        }
    }

    fun dispose() {
        activeToken++
        generator.cancelActive()
        activeJob?.cancel()
        activeJob = null
        generator.close()
    }

    private fun persistConversation() {
        runCatching {
            val arr = JSONArray()
            ui.messages.takeLast(MAX_PERSISTED_MESSAGES).forEach { m ->
                arr.put(
                    JSONObject()
                        .put("role", m.role)
                        .put("text", m.text)
                        .put("modelId", m.modelId ?: JSONObject.NULL)
                        .put("modelName", m.modelName ?: JSONObject.NULL)
                        .put("timestampMs", m.timestampMs)
                        .put("proactive", m.proactive)
                        .put("meta", m.meta ?: JSONObject.NULL)
                )
            }
            prefs.edit().putString(KEY_MESSAGES, arr.toString()).apply()
        }
    }

    private fun loadPersisted() {
        runCatching {
            val raw = prefs.getString(KEY_MESSAGES, null) ?: return
            val arr = JSONArray(raw)
            val loaded = ArrayList<ChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val role = o.optString("role")
                val text = o.optString("text")
                if ((role != "user" && role != "assistant") || text.isBlank()) continue
                loaded.add(
                    ChatMessage(
                        role = role,
                        text = text,
                        modelId = o.optString("modelId").takeIf { it.isNotBlank() && it != "null" },
                        modelName = o.optString("modelName").takeIf { it.isNotBlank() && it != "null" },
                        timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                        proactive = o.optBoolean("proactive", false),
                        meta = o.optString("meta").takeIf { it.isNotBlank() && it != "null" },
                    )
                )
            }
            ui = ui.copy(messages = loaded.takeLast(MAX_PERSISTED_MESSAGES))
        }
    }

    companion object {
        private const val KEY_FREQ = "commentary_frequency"
        private const val KEY_MESSAGES = "messages_v1"
        private const val KEY_SELECTED_MODEL = "selected_model_id"
        private const val MAX_PERSISTED_MESSAGES = 60
    }
}
