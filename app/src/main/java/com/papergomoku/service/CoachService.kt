package com.papergomoku.service

import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LlmGuard
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.CoachReport
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import com.papergomoku.system.SystemSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * AI 教练：基于真实分析结果生成「为什么推荐/为什么别处不好/威胁/反击/改进」。
 * 本地主力语言模型（Qwen2.5-1.5B）已下载且资源允许时实际调用；否则退回确定性教练模板并明确标注。
 */
class CoachService(
    private val llmRunner: LlamaCli,
    private val modelManager: ModelDownloadManager,
    private val settings: ProSettings,
    private val snapshotProvider: () -> SystemSnapshot
) {
    suspend fun generate(
        state: GameState,
        result: ProAnalysisResult,
        onProgress: (String) -> Unit = {}
    ): CoachReport = withContext(Dispatchers.Default) {
        val fallback = deterministicCoach(state, result)
        val model = ModelCatalog.byId(ModelCatalog.QWEN_ID) ?: return@withContext CoachReport(fallback, "确定性教练模板（基于真实引擎数据）", System.currentTimeMillis())
        val snapshot = runCatching { snapshotProvider() }.getOrNull()
        val gate = snapshot?.let { SystemMonitor.llmGate(it, result.tier.label) }
        if (modelManager.isReady(model).not() || !llmRunner.binaryAvailable() || !settings.isModelEnabled(model.id)) {
            return@withContext CoachReport(
                fallback + "\n\n（主力语言模型未下载/未启用，以上为基于真实引擎数据的规则化教练讲解。）",
                "确定性教练模板（基于真实引擎数据，未调用语言模型）",
                System.currentTimeMillis()
            )
        }
        if (gate != null && !gate.allowed) {
            return@withContext CoachReport(
                fallback + "\n\n（${gate.reason}，已退回规则化教练讲解。）",
                "确定性教练模板（资源降载，未调用语言模型）",
                System.currentTimeMillis()
            )
        }
        onProgress("${model.displayName} 正在生成教练讲解（本地 CPU，仅使用结构化事实）…")
        val facts = buildFacts(state, result)
        val allowedCoords = allowedCoords(state, result)
        val percents = result.winRate?.let { setOf(it.blackLow, it.blackHigh, it.whiteLow, it.whiteHigh) } ?: emptySet()
        val metrics = allowedMetrics(result)
        val prompt = "你是一名耐心的五子棋教练。请只根据下面的真实数据，用通俗中文回答：1）为什么推荐第一候选，2）为什么第二/三候选不是首选（仅按已有引擎/棋型数据说明），3）当前最大威胁，4）对手最强反击或必须防守的点，5）下一步改进建议。只允许引用数据中存在的坐标与百分比区间，不得编造新坐标、胜率、节点或深度。150–260字。\n\n$facts"
        try {
            val ctx = currentCoroutineContext()
            val run = llmRunner.generate(
                spec = model,
                system = "你是本地离线五子棋教练，只能使用提供的真实结构化数据，严禁编造坐标、胜率、节点、深度或引擎排名。",
                prompt = prompt,
                maxTokens = 300,
                timeoutMs = 90_000L,
                threads = snapshot?.let { SystemMonitor.suggestedThreads(it).coerceAtLeast(1) } ?: 2,
                isCancelled = { !ctx.isActive }
            )
            val guarded = LlmGuard.sanitize(run.text, allowedCoords, percents, metrics)
            val warn = if (guarded.warnings.isEmpty()) "" else "\n\n⚠ 数据约束器过滤：" + guarded.warnings.joinToString("；")
            CoachReport(
                text = guarded.text + warn,
                generatedBy = "${model.displayName} · 本地 llama.cpp（${run.elapsedMs}ms，输出已做坐标/百分比约束）",
                createdAt = System.currentTimeMillis()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CoachReport(
                fallback + "\n\n（本地模型生成失败：${e.message ?: "未知错误"}；以上为规则化教练讲解。）",
                "确定性教练模板（本地模型失败后回退）",
                System.currentTimeMillis()
            )
        }
    }

    fun deterministicCoach(state: GameState, result: ProAnalysisResult): String {
        val best = result.best
        val sb = StringBuilder()
        if (best != null) {
            sb.append("【为什么推荐 ${best.coord}】\n")
            sb.append("来源：${best.sources.joinToString("、")}。${best.explanation}。")
            if (best.evalText != null) sb.append(" Rapfi 评分：${best.evalText}。")
            sb.append("\n\n【其他候选为什么不是首选】\n")
            val others = result.candidates.filter { it.rank != best.rank }
            if (others.isEmpty()) {
                sb.append("当前有效候选不足 2 个。")
            } else {
                for (c in others) {
                    sb.append("${c.rank}. ${c.coord}（${c.sources.joinToString("、")}）：${c.explanation}")
                    if (c.evalText != null) sb.append("，评分 ${c.evalText}") else sb.append("，未提供独立评分")
                    sb.append("。相对第 1 候选，引擎搜索排序更靠后；本应用未对每个候选做精确评分差量化，因此不虚构差距。\n")
                }
            }
        } else {
            sb.append("尚无推荐候选。\n")
        }
        sb.append("\n【当前威胁与必须防守】\n")
        sb.append(result.threats.describeFor(GameState.BLACK)).append("\n")
        sb.append(result.threats.describeFor(GameState.WHITE)).append("\n")
        if (result.threats.mustBlock.isNotEmpty()) {
            sb.append("分析方必须优先处理对手的立即成五点：${result.threats.mustBlock.joinToString("、") { Coord.name(it.first, it.second) }}。\n")
        } else {
            sb.append("棋型扫描未发现对手当前有立即成五点。\n")
        }
        if (result.threats.opponentOpenFourDanger.isNotEmpty()) {
            sb.append("需要留意对手下一手可形成活四的点：${result.threats.opponentOpenFourDanger.joinToString("、") { Coord.name(it.first, it.second) }}。\n")
        }
        sb.append("\n【对手最强反击 / 改进建议】\n")
        sb.append("落子前依次检查：① 自己能否直接成五；② 对手是否有成五点必须封堵；③ 对手是否能成活四；④ 是否存在双三/双四。")
        sb.append("引擎关系：${result.divergenceNote}。")
        if (result.verificationNotes.isNotEmpty()) sb.append("复核记录：${result.verificationNotes.joinToString("；")}。")
        sb.append("\n")
        return sb.toString().trim()
    }

    private fun buildFacts(state: GameState, result: ProAnalysisResult): String {
        val sb = StringBuilder()
        sb.append("棋盘 ${result.cols}×${result.rows}，分析方 ${GameState.colorName(result.analyzingColor)}，档位 ${result.tier.label}，已录入 ${state.history.size} 手。\n")
        sb.append("近 10 手：").append(state.history.takeLast(10).joinToString("、") { "${GameState.colorName(it.color)} ${Coord.name(it.x, it.y)}" }.ifEmpty { "空盘" }).append("\n")
        sb.append("候选：\n")
        for (c in result.candidates) {
            sb.append("${c.rank}. ${c.coord}（${c.sources.joinToString("、")}）：${c.explanation}")
            c.evalText?.let { sb.append("，评分 $it") }
            sb.append("\n")
        }
        sb.append("引擎：").append(result.engineOpinions.joinToString("；") { op ->
            if (op.available && op.coord != null) "${op.engineName} 首选 ${op.coord}" + (op.evalText?.let { " 评分$it" } ?: "")
            else "${op.engineName} 无有效意见（${op.note}）"
        }).append("\n")
        sb.append("引擎关系：${result.divergenceNote}\n")
        sb.append("威胁：黑方 ").append(result.threats.black.threats.joinToString("；") { it.description }.ifEmpty { "无明显棋型" })
            .append("；白方 ").append(result.threats.white.threats.joinToString("；") { it.description }.ifEmpty { "无明显棋型" }).append("\n")
        if (result.threats.mustBlock.isNotEmpty()) sb.append("必须防守：").append(result.threats.mustBlock.joinToString("、") { Coord.name(it.first, it.second) }).append("\n")
        if (result.threats.opponentOpenFourDanger.isNotEmpty()) sb.append("对手活四危险点：").append(result.threats.opponentOpenFourDanger.joinToString("、") { Coord.name(it.first, it.second) }).append("\n")
        sb.append("局势：${result.advantageText}\n")
        result.winRate?.let { sb.append("胜率估算：黑 ${it.blackLow}%–${it.blackHigh}%，白 ${it.whiteLow}%–${it.whiteHigh}%（${it.confidence}，非精确值）\n") }
        return sb.toString()
    }

    private fun allowedCoords(state: GameState, result: ProAnalysisResult): Set<String> {
        val set = HashSet<String>()
        state.history.forEach { set.add(Coord.name(it.x, it.y)) }
        result.candidates.forEach { set.add(it.coord) }
        Regex("""[A-Z]{1,2}[0-9]{1,2}""").findAll(buildFacts(state, result)).forEach { set.add(it.value) }
        return set
    }

    private fun allowedMetrics(result: ProAnalysisResult): Set<String> {
        val set = HashSet<String>()
        result.engineOpinions.forEach { op ->
            op.depth?.let { set.add(it.toString()) }
            op.nodes?.let { set.add(it.toString()) }
            op.speed?.let { set.add(it.toString()) }
        }
        return set
    }
}