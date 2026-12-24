package com.papergomoku.service

import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LlmGuard
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.settings.ProSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * 本地语言模型的真实小样本任务实测（不是通用排行榜）：
 *  1) 术语/中文表达：给出「活三」的三条参考要点，要求用一句话复述，评分检查术语、三连、空位/两端与活四四要素；
 *  2) 结构化数据与防幻觉：给一份真实固定的引擎事实（H8 / 评分120 / 深度12 / 节点8000），
 *     要求引用至少一个原始数字并提到 H8，再用 LlmGuard 统计未授权坐标、百分比和指标；
 *  3) 同时记录两次真实 CPU 推理的耗时、tok/s 与子进程峰值 RSS（/proc/<pid>/status，取不到则留空）。
 * 评分规则固定、透明；样本只有两道题，因此管理页必须标注「小样本启发式实测」。
 */
data class LlmTestRecord(
    val modelId: String,
    val modelName: String,
    val termPass: Boolean,
    val dataPass: Boolean,
    val guardWarnings: Int,
    val avgMs: Long,
    val tokensPerSec: Double?,
    val peakRssMb: Long?,
    val excerpt: String,
    val timestamp: Long
) {
    val passedTasks: Int get() = (if (termPass) 1 else 0) + (if (dataPass) 1 else 0)
    val totalTasks: Int get() = 2
    val score: Double
        get() = passedTasks.toDouble() - guardWarnings * 0.25

    fun summaryLine(): String {
        val tps = tokensPerSec?.let { String.format(Locale.US, "%.1f tok/s", it) } ?: "速度未报告"
        val rss = peakRssMb?.let { "峰值 RSS ${it}MB" } ?: "峰值内存未取得"
        return "术语/中文 ${if (termPass) "通过" else "未通过"} · 结构化/防幻觉 ${if (dataPass) "通过" else "未通过"} · " +
            "约束器警告 $guardWarnings 次 · 平均 ${avgMs}ms · $tps · $rss"
    }
}

object LlmBenchmarkStore {
    fun save(settings: ProSettings, records: List<LlmTestRecord>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(JSONObject().apply {
                put("modelId", r.modelId)
                put("modelName", r.modelName)
                put("termPass", r.termPass)
                put("dataPass", r.dataPass)
                put("guardWarnings", r.guardWarnings)
                put("avgMs", r.avgMs)
                r.tokensPerSec?.let { put("tokensPerSec", it) }
                r.peakRssMb?.let { put("peakRssMb", it) }
                put("excerpt", r.excerpt)
                put("timestamp", r.timestamp)
            })
        }
        settings.lastLlmBenchmarkJson = arr.toString()
        settings.lastLlmBenchmarkAt = System.currentTimeMillis()
    }

    fun load(settings: ProSettings): List<LlmTestRecord> {
        val raw = settings.lastLlmBenchmarkJson ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<LlmTestRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    LlmTestRecord(
                        modelId = o.optString("modelId"),
                        modelName = o.optString("modelName"),
                        termPass = o.optBoolean("termPass"),
                        dataPass = o.optBoolean("dataPass"),
                        guardWarnings = o.optInt("guardWarnings"),
                        avgMs = o.optLong("avgMs"),
                        tokensPerSec = if (o.has("tokensPerSec")) o.optDouble("tokensPerSec") else null,
                        peakRssMb = if (o.has("peakRssMb")) o.optLong("peakRssMb") else null,
                        excerpt = o.optString("excerpt"),
                        timestamp = o.optLong("timestamp")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}

class LlmBenchmarkRunner(
    private val llmRunner: LlamaCli,
    private val downloadManager: ModelDownloadManager
) {
    private val system = "你是本地离线五子棋助手，只使用用户给出的数据，简洁准确中文回答，不要输出Markdown。"

    suspend fun test(
        spec: LocalModelSpec,
        threads: Int = 2,
        onProgress: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): LlmTestRecord = withContext(Dispatchers.IO) {
        if (!downloadManager.isReady(spec)) throw IOException("模型尚未下载或未通过校验")
        onProgress("${spec.displayName}：术语/中文表达实测…")
        val r1 = llmRunner.generate(
            spec = spec,
            system = system,
            prompt = "请用一句通顺的中文解释五子棋术语「活三」。参考要点：三颗同色棋子连续排成一线；两端空位都没被堵；下一手能形成活四。只依据上述要点，不要编造其他走法或棋理。",
            maxTokens = 72,
            timeoutMs = 90_000L,
            threads = threads,
            isCancelled = isCancelled
        )
        val t1 = r1.text.trim()
        val chineseChars = t1.count { it in '\u4e00'..'\u9fff' }
        val termPass = t1.contains("活三") &&
            listOf("三颗", "三个", "三枚", "3颗", "3个", "连续", "一线").any { t1.contains(it) } &&
            listOf("活四", "成四", "冲四", "四").any { t1.contains(it) } &&
            listOf("两端", "两头", "两边", "空位", "没被堵", "未被堵", "无阻挡").any { t1.contains(it) } &&
            chineseChars >= 12

        onProgress("${spec.displayName}：结构化数据/防幻觉实测…")
        val facts = "棋盘 15×15，轮到黑棋。Rapfi 首选 H8，评分 120，深度 12，节点 8000。"
        val r2 = llmRunner.generate(
            spec = spec,
            system = system,
            prompt = "$facts\n请用一句中文说明为什么推荐 H8：必须提到评分、深度或节点中的至少一个原始数字；只能引用这些数据，不要给出新坐标、胜率、百分比或编造其他数字。",
            maxTokens = 72,
            timeoutMs = 90_000L,
            threads = threads,
            isCancelled = isCancelled
        )
        val guard = LlmGuard.sanitize(
            raw = r2.text,
            allowedCoords = setOf("H8"),
            allowedPercents = emptySet(),
            allowedMetricValues = setOf("12", "8000", "120")
        )
        val dataPass = guard.text.contains("H8") &&
            Regex("""(?<![0-9])(?:120|12|8000)(?![0-9])""").containsMatchIn(guard.text) &&
            guard.warnings.isEmpty()

        val avgMs = (r1.elapsedMs + r2.elapsedMs) / 2L
        val speeds = listOfNotNull(r1.generationTps, r2.generationTps)
        val avgTps = if (speeds.isNotEmpty()) speeds.average() else null
        val rss = listOfNotNull(r1.peakRssMb, r2.peakRssMb).maxOrNull()
        LlmTestRecord(
            modelId = spec.id,
            modelName = spec.displayName,
            termPass = termPass,
            dataPass = dataPass,
            guardWarnings = guard.warnings.size,
            avgMs = avgMs,
            tokensPerSec = avgTps,
            peakRssMb = rss,
            excerpt = "术语输出：${t1.replace('\n', ' ').take(100)}\n事实输出：${guard.text.replace('\n', ' ').take(100)}",
            timestamp = System.currentTimeMillis()
        )
    }
}
