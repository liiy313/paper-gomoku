package com.papergomoku.llm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max

/**
 * llama.cpp CLI 本地推理封装。
 * APK 内置 arm64-v8a 的 libllama-cli.so（纯 CPU 静态 c++ 运行时），模型运行时读取本地 GGUF。
 * 默认每次推理启动独立进程；问棋显式启用常驻会话，切模型、停止或卸载时释放权重内存。全程不调用云端 API。
 */
class LlamaCli(
    private val context: Context,
    private val binaryOverride: File? = null,
    private val downloadManager: ModelDownloadManager = ModelDownloadManager(context),
    private val resident: Boolean = false,
) {
    data class LlmRunResult(
        val text: String,
        val elapsedMs: Long,
        val generationTps: Double?,
        val promptTokensPerSec: Double?,
        val peakRssMb: Long? = null
    )

    private val binary: File
        get() = binaryOverride ?: File(context.applicationInfo.nativeLibraryDir, "libllama-cli.so")

    private data class ResidentKey(
        val modelId: String,
        val system: String,
        val maxTokens: Int,
        val threads: Int,
    )

    private val residentLock = Any()
    @Volatile private var residentSession: ResidentLlamaSession? = null
    @Volatile private var residentKey: ResidentKey? = null
    @Volatile private var activeOneShotProcess: Process? = null

    fun binaryAvailable(): Boolean = binary.isFile

    fun modelAvailable(spec: LocalModelSpec): Boolean = downloadManager.isReady(spec) && File(
        context.filesDir, "llm-models/${spec.fileName}"
    ).isFile

    suspend fun generate(
        spec: LocalModelSpec,
        system: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long = 120_000L,
        threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
        isCancelled: () -> Boolean = { false }
    ): LlmRunResult = withContext(Dispatchers.IO) {
        ModelRuntime.beginInference(spec.id)
        try {
        val exe = binary
        if (!exe.isFile) throw IOException("本地推理组件 libllama-cli.so 缺失，请安装完整 APK")
        if (!exe.canExecute() && !exe.setExecutable(true)) throw IOException("无法执行本地推理组件")
        val model = downloadManager.modelFile(spec)
        if (!downloadManager.isReady(spec) || !model.isFile) {
            throw IOException("模型「${spec.displayName}」尚未下载或未通过校验")
        }
        if (resident) {
            return@withContext generateResident(
                spec = spec,
                system = system,
                prompt = prompt,
                maxTokens = maxTokens,
                timeoutMs = timeoutMs,
                threads = threads,
                isCancelled = isCancelled,
                exe = exe,
                model = model,
            )
        }
        val startedAt = System.nanoTime()
        // R1 需要“受控思考 + 正式回答”的完整空间；单次和常驻统一最低 512，避免短预算只返回残余分析。
        val effectiveMaxTokens = if (spec.id == ModelCatalog.DEEPSEEK_ID) max(maxTokens, 512) else maxTokens
        val temperature = if (spec.id == ModelCatalog.DEEPSEEK_ID) 0.0 else 0.2
        val cmd = listOf(
            exe.absolutePath,
            "-m", model.absolutePath,
            "-sys", system,
            "-p", prompt,
            "-n", effectiveMaxTokens.toString(),
            "-c", "2048",
            "-t", threads.toString(),
            "--temp", temperature.toString(),
            "--top-p", "0.9",
            "--no-display-prompt",
            "-st",
            "--no-warmup",
            "--simple-io",
            "--repeat-penalty", "1.18",
            "-co", "off"
        ).toMutableList()
        if (spec.id == ModelCatalog.DEEPSEEK_ID) {
            // 与常驻问棋一致：保留真实 R1 思考，128 token 后进入正式回答；贪心解码避免随机漏要点。
            cmd.add("--reasoning-budget")
            cmd.add(DEEPSEEK_REASONING_BUDGET.toString())
        }
        spec.chatTemplate?.let {
            cmd.add("--chat-template")
            cmd.add(it)
        }
        val builder = ProcessBuilder(cmd)
        builder.directory(context.filesDir)
        builder.redirectErrorStream(true)
        val env = builder.environment()
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val oldPath = env["LD_LIBRARY_PATH"]
        val libDirs = listOfNotNull(nativeDir?.takeIf { it.isNotBlank() }, oldPath?.takeIf { it.isNotBlank() })
        if (libDirs.isNotEmpty()) env["LD_LIBRARY_PATH"] = libDirs.joinToString(":")
        val process = try {
            builder.start().also { activeOneShotProcess = it }
        } catch (e: Exception) {
            throw IOException("无法启动本地语言模型进程：${e.message}")
        }
        // 关闭子进程 stdin（EOF）：llama-cli 即使单轮也应收到标准输入结束信号，避免等待交互输入
        runCatching { process.outputStream.close() }
        val output = StringBuilder()
        val peakRssKb = java.util.concurrent.atomic.AtomicLong(0L)
        // 通过公共父类 Process 反射调用 pid()：直接对包私有实现类反射在 JDK17 会因模块访问失败
        val pid = runCatching { (Process::class.java.getMethod("pid").invoke(process) as Number).toLong() }.getOrNull()
        val rssMonitor = if (pid != null && pid > 0) Thread({
            val statusFile = File("/proc/$pid/status")
            while (process.isAlive) {
                runCatching {
                    if (statusFile.isFile) {
                        statusFile.forEachLine { line ->
                            if (line.startsWith("VmRSS:")) {
                                val kb = line.removePrefix("VmRSS:").trim().substringBefore(' ').toLongOrNull()
                                if (kb != null) {
                                    var prev: Long
                                    do {
                                        prev = peakRssKb.get()
                                    } while (kb > prev && !peakRssKb.compareAndSet(prev, kb))
                                }
                            }
                        }
                    }
                }
                try { Thread.sleep(80) } catch (_: InterruptedException) { break }
            }
        }, "llama-cli-rss").apply { isDaemon = true; start() } else null
        val reader = Thread({
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(output) { output.append(buf, 0, n) }
                    }
                }
            } catch (_: Exception) {
            }
        }, "llama-cli-reader").apply { isDaemon = true; start() }

        try {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (true) {
                if (isCancelled()) {
                    process.destroyForcibly()
                    throw java.util.concurrent.CancellationException("本地模型推理已取消")
                }
                if (process.waitFor(100, TimeUnit.MILLISECONDS)) break
                if (System.nanoTime() > deadline) {
                    process.destroyForcibly()
                    throw IOException("本地模型推理超时（${timeoutMs / 1000} 秒），可降低档位或关闭其他应用后重试")
                }
            }
            reader.join(800)
            rssMonitor?.join(200)
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            val raw = synchronized(output) { output.toString() }
            val parsed = if (spec.id == ModelCatalog.DEEPSEEK_ID) {
                parseResidentOutput(raw, prompt, spec.id)
            } else {
                parseOutput(raw, prompt)
            }
            if (parsed.text.isBlank()) {
                if (spec.id == ModelCatalog.DEEPSEEK_ID) {
                    throw IOException("DeepSeek 本轮思考未形成完整回答，请重试")
                }
                throw IOException("本地模型没有返回有效文本（原始输出末尾：${raw.takeLast(160).replace('\n', ' ')}）")
            }
            recordStats(spec.id, elapsedMs, parsed.generationTps)
            val peakRssMb = peakRssKb.get().takeIf { it > 0L }?.let { it / 1024L }
            LlmRunResult(parsed.text, elapsedMs, parsed.generationTps, parsed.promptTps, peakRssMb)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            if (activeOneShotProcess === process) activeOneShotProcess = null
            reader.interrupt()
            rssMonitor?.interrupt()
        }
        } finally {
            ModelRuntime.endInference(spec.id)
        }
    }

    private fun generateResident(
        spec: LocalModelSpec,
        system: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long,
        threads: Int,
        isCancelled: () -> Boolean,
        exe: File,
        model: File,
    ): LlmRunResult = synchronized(residentLock) {
        val key = ResidentKey(spec.id, system, maxTokens, threads)
        var session = residentSession
        if (session == null || !session.isAlive || residentKey != key) {
            residentSession?.close()
            residentSession = null
            residentKey = key
            val startedAt = System.nanoTime()
            session = ResidentLlamaSession.start(
                spec = spec,
                system = system,
                maxTokens = maxTokens,
                threads = threads,
                exe = exe,
                model = model,
                workingDir = context.filesDir,
                nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                timeoutMs = timeoutMs,
                isCancelled = isCancelled,
                onCreated = {
                    residentSession = it
                    RESIDENTS.addIfAbsent(this)
                },
            )
            residentSession = session
            val generated = session.generate(prompt, timeoutMs, isCancelled)
            val parsed = parseResidentOutput(generated.raw, generated.prompt, spec.id)
            if (parsed.text.isBlank()) {
                if (spec.id == ModelCatalog.DEEPSEEK_ID) {
                    throw IOException("DeepSeek 本轮思考未形成完整回答，请重试")
                }
                throw IOException("本地模型没有返回正式回答（原始输出末尾：${generated.raw.takeLast(160).replace('\n', ' ')}）")
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            recordStats(spec.id, elapsedMs, parsed.generationTps)
            return@synchronized LlmRunResult(
                parsed.text,
                elapsedMs,
                parsed.generationTps,
                parsed.promptTps,
                generated.peakRssMb,
            )
        }
        val generated = session.generate(prompt, timeoutMs, isCancelled)
        // 新会话与热会话必须使用同一模型专用解析器，不能第二轮就退回通用规则。
        val parsed = parseResidentOutput(generated.raw, generated.prompt, spec.id)
        if (parsed.text.isBlank()) {
            if (spec.id == ModelCatalog.DEEPSEEK_ID) {
                // 热会话同样不得把内部思考或 CLI 原始日志塞进错误卡。
                throw IOException("DeepSeek 本轮思考未形成完整回答，请重试")
            }
            throw IOException("本地模型没有返回正式回答（原始输出末尾：${generated.raw.takeLast(160).replace('\n', ' ')}）")
        }
        recordStats(spec.id, generated.elapsedMs, parsed.generationTps)
        LlmRunResult(parsed.text, generated.elapsedMs, parsed.generationTps, parsed.promptTps, generated.peakRssMb)
    }

    fun cancelActive() {
        activeOneShotProcess?.destroyForcibly()
        residentSession?.close()
        residentSession = null
        residentKey = null
        RESIDENTS.remove(this)
    }

    fun close() {
        cancelActive()
    }

    private fun recordStats(modelId: String, elapsedMs: Long, tps: Double?) {
        runCatching { downloadManager.recordInference(modelId, elapsedMs, tps) }
    }

    data class Parsed(val text: String, val generationTps: Double?, val promptTps: Double?)

    companion object {
        /** DeepSeek 思考段预算；其余 token 留给用户真正看得见的正式回答。 */
        internal const val DEEPSEEK_REASONING_BUDGET = 128
        private val RESIDENTS = CopyOnWriteArrayList<LlamaCli>()
        private val ANSI = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
        private val SPECIAL = Regex("""<\|[^|>]{1,40}\|>""")
        private val THINK = Regex("""<think>[\s\S]*?</think>""")
        private val THINK_BRACKET = Regex("""\[Start thinking\][\s\S]*?\[End thinking\]""")
        private val UNCLOSED_THINK_BRACKET = Regex("""\[Start thinking\][\s\S]*$""")
        // DeepSeek 蒸馏模型用通用 ChatML 模板直答时，缺少其原生结束符可能继续伪造下一轮对话；截断后续 user/assistant 文本。
        private val FAKE_TURN_LEAK = Regex("""(?:\s{2,}|\n)\s*(?:user|assistant|system)\b[\s\S]*$""", RegexOption.IGNORE_CASE)
        private val GEN_TPS = Regex("""Generation:\s*([0-9.]+)\s*t/s""")
        private val PROMPT_TPS = Regex("""Prompt:\s*([0-9.]+)\s*t/s""")

        // llama-cli 可能输出原标签，也可能把同一事件渲染为 [End thinking]。
        private val DEEPSEEK_THINK_END = Regex("""</think>|\[End thinking]""", RegexOption.IGNORE_CASE)

        private fun hasPromptEcho(clean: String, prompt: String): Boolean {
            val p = prompt.trim()
            return p.isNotEmpty() && (
                clean.startsWith("> $p") || clean.contains("\n> $p") ||
                    (clean.contains("... (truncated)") && clean.contains("> ${p.take(48)}"))
                )
        }

        fun parseResidentOutput(raw: String, prompt: String): Parsed =
            parseResidentOutput(raw, prompt, null)

        /**
         * DeepSeek-R1 Distill 原生模板通常没有开头 <think>，只有思考结束标记。
         * 同时兼容 GGUF 字面量 </think> 与 llama-cli 的 [End thinking] 显示形式；取最后一次结束标记后的正式回答。
         * 两种标记都没出现才说明仍在思考中段，不能把思考或统计当成回答。
         */
        fun parseResidentOutput(raw: String, prompt: String, modelId: String?): Parsed {
            val clean = ANSI.replace(raw, "").replace("\r\n", "\n").replace('\r', '\n')
            // 只有检测到真实完整/截断回显才剥离 prompt；正文恰好以问题开头时必须保留。
            val base = parseOutput(raw, if (hasPromptEcho(clean, prompt)) prompt else "")
            if (modelId != ModelCatalog.DEEPSEEK_ID) return base
            val thinkEnd = DEEPSEEK_THINK_END.findAll(clean).lastOrNull()
                ?: return Parsed("", base.generationTps, base.promptTps)
            val formal = parseOutput(clean.substring(thinkEnd.range.last + 1), "")
            return Parsed(formal.text, base.generationTps, base.promptTps)
        }

        fun parseOutput(raw: String, prompt: String): Parsed {
            val clean = ANSI.replace(raw, "").replace("\r\n", "\n").replace('\r', '\n')
            val p = prompt.trim()
            val gen = GEN_TPS.find(clean)?.groupValues?.get(1)?.toDoubleOrNull()
            val ptps = PROMPT_TPS.find(clean)?.groupValues?.get(1)?.toDoubleOrNull()
            var answer: String
            val fullEcho = "> $p"
            val fullAt = if (p.isNotEmpty()) clean.lastIndexOf(fullEcho) else -1
            if (p.isEmpty()) {
                answer = clean
            } else if (fullAt >= 0) {
                answer = clean.substring(fullAt + fullEcho.length)
            } else {
                // C++ 按 500 字节截断而非 Kotlin 字符；用真实后缀 + 提示词开头定位，兼容中文截断。
                val suffix = " ... (truncated)"
                val truncatedAt = clean.indexOf(suffix)
                val hasPromptStart = p.isNotEmpty() && clean.contains("> ${p.take(48)}")
                if (truncatedAt >= 0 && hasPromptStart) {
                    answer = clean.substring(truncatedAt + suffix.length)
                } else {
                    val promptAt = clean.indexOf(p)
                    if (p.isNotEmpty() && promptAt == 0) {
                        answer = clean.substring(promptAt + p.length)
                    } else {
                        // 无 --no-display-prompt 的兼容路径：跳过整行回显，而不是从提示词中间截断。
                        val marker = clean.lastIndexOf("\n> ")
                        if (marker >= 0) {
                            val after = clean.substring(marker + 3)
                            val nl = after.indexOf('\n')
                            answer = if (nl >= 0) after.substring(nl + 1) else ""
                        } else {
                            answer = clean
                        }
                    }
                }
            }
            val endMarkers = listOf(
                "\n[ Prompt:", "\n[ Generation:", "\nExiting...", "\n\n[ Prompt:", "\n> ",
                "<|im_end|>", "<|im_start|>", "<｜end▁of▁sentence｜>", "</assistant>",
            )
            var end = answer.length
            for (m in endMarkers) {
                val idx = answer.indexOf(m)
                if (idx >= 0 && idx < end) end = idx
            }
            answer = answer.substring(0, end)
            answer = THINK.replace(answer, "")
            answer = THINK_BRACKET.replace(answer, "")
            answer = UNCLOSED_THINK_BRACKET.replace(answer, "")
            answer = Regex("""</?think>""", RegexOption.IGNORE_CASE).replace(answer, "")
            answer = SPECIAL.replace(answer, "")
            answer = Regex("""<｜[^｜>]{1,40}｜>""").replace(answer, "")
            answer = FAKE_TURN_LEAK.replace(answer, "")
            answer = answer.lines().filterNot { rawLine ->
                val t = rawLine.trim()
                t.startsWith("【真实棋盘】") || t.startsWith("【本轮可追溯引擎结果】") ||
                    t.startsWith("【较早对话滚动摘要】") || t.startsWith("【最近 ") ||
                    t.startsWith("【用户本轮问题】") || t.startsWith("（无更早对话）") ||
                    t.startsWith("（无历史对话") || t.startsWith("请直接回答") ||
                    t.startsWith("请按真实元数据") || t.contains("... (truncated)") ||
                    t.startsWith("前情：") || t.startsWith("近对话：") ||
                    t.startsWith("最近对话：") || t.startsWith("用户话题：") ||
                    t.startsWith("局面：") || t.startsWith("引擎：") ||
                    t.startsWith("问题：") || t.startsWith("用户问题：") ||
                    t.startsWith("真实模型元数据：") ||
                    (t.startsWith("棋盘") && t.contains("当前轮次=")) ||
                    t.startsWith("自动应手 Rapfi：") || t.startsWith("综合候选首选：") ||
                    t.startsWith("系统：") || t.startsWith("系统:") ||
                    t.startsWith("System:", ignoreCase = true) ||
                    t.contains("无法直接访问外部引擎") ||
                    Regex("建议(?:用户)?先运行(?:一下)?分析").containsMatchIn(t)
            }.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
            val qMarker = "【用户本轮问题】"
            val qIdx = answer.lastIndexOf(qMarker)
            if (qIdx >= 0) {
                answer = answer.substring(qIdx + qMarker.length).trimStart('\n', ' ', '\t')
            }
            answer = answer.replace(Regex("""(?m)^\s*(?:助手|assistant|回复|答案)\s*[:：]\s*""", RegexOption.IGNORE_CASE), "")
            answer = answer.replace(Regex("""^\s*(?:好的[，,]?\s*)?我(?:们)?(?:先)?来?(?:想想|思考一下)(?:这个问题)?[。！!]?\s*"""), "")
            answer = answer.replace(Regex("""\n{3,}"""), "\n\n").trim()
            if (answer.startsWith(">")) answer = answer.removePrefix(">").trim()
            return Parsed(answer, gen, ptps)
        }

        fun closeResident(modelId: String): Int {
            var closed = 0
            RESIDENTS.forEach { runner ->
                if (runner.residentKey?.modelId == modelId) {
                    runner.cancelActive()
                    closed++
                }
            }
            return closed
        }

        fun formatTps(tps: Double?): String =
            if (tps != null && tps > 0) String.format(Locale.US, "%.1f tok/s", tps) else "速度未报告"
    }
}