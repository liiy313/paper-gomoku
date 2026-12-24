package com.papergomoku.service

import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LlmGuard
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.MoveReview
import com.papergomoku.model.ReviewReport
import com.papergomoku.model.ThreatDetector
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import com.papergomoku.system.SystemSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 完整复盘：按录入顺序逐手重建当时局面并评价（调用 MoveEvaluator），再汇总双方表现、最佳棋步、
 * 关键失误、错失胜机、转折点与改进建议。可选调用本地主力语言模型生成叙述总结，但数字/坐标仍以结构化数据为准。
 */
class ReviewService(
    private val evaluator: MoveEvaluator,
    private val llmRunner: LlamaCli? = null,
    private val modelManager: ModelDownloadManager? = null,
    private val settings: ProSettings? = null,
    private val snapshotProvider: (() -> SystemSnapshot)? = null
) {
    suspend fun generate(
        state: GameState,
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
        allowLlm: Boolean = true
    ): ReviewReport = withContext(Dispatchers.Default) {
        val history = state.stones()
        if (history.isEmpty()) throw IllegalStateException("还没有可复盘的棋步")
        val cols = state.cols
        val rows = state.rows
        val n = history.size
        val budget = when {
            n <= 20 -> 320L
            n <= 50 -> 220L
            else -> 150L
        }
        val reviewed = ArrayList<MoveReview>(n)
        var engineAny = false
        for (i in 0 until n) {
            currentCoroutineContext().ensureActive()
            onProgress(i + 1, n, "正在重建第 ${i + 1} 手落子前的局面并分析 ${GameState.colorName(history[i].color)} ${Coord.name(history[i].x, history[i].y)}…")
            val r = evaluator.evaluate(cols, rows, history, i, budgetMs = budget, allowEngine = true)
            if (r.engineBestCoord != null) engineAny = true
            reviewed.add(r)
        }
        onProgress(n, n, "汇总双方表现与关键转折…")
        val report = summarize(state, history, reviewed, engineAny)
        if (!allowLlm || llmRunner == null || modelManager == null || settings == null || snapshotProvider == null) return@withContext report
        val model = ModelCatalog.byId(ModelCatalog.QWEN_ID) ?: return@withContext report
        if (!modelManager.isReady(model) || !llmRunner.binaryAvailable() || !settings.isModelEnabled(model.id)) return@withContext report
        val snapshot = runCatching { snapshotProvider() }.getOrNull() ?: return@withContext report
        val gate = SystemMonitor.llmGate(snapshot, "Extra High")
        if (!gate.allowed) return@withContext report.copy(
            llmNarrative = "（${gate.reason}，本次复盘未调用语言模型，以上为专业引擎逐步分析生成的规则化报告。）"
        )
        onProgress(n, n, "${model.displayName} 正在根据真实复盘数据生成整盘总结…")
        val facts = buildFacts(report)
        val coords = HashSet<String>()
        history.forEach { coords.add(Coord.name(it.x, it.y)) }
        reviewed.forEach { r -> r.engineBestCoord?.let { coords.add(it) } }
        val percents = HashSet<Int>()
        report.accuracyBlack?.let { percents.add(it.roundToInt()) }
        report.accuracyWhite?.let { percents.add(it.roundToInt()) }
        val prompt = "请根据下面的真实逐步复盘数据，用中文写一段160–260字的整盘总结：概括双方表现、关键转折、最佳棋步与主要失误、改进建议。只能使用给出的棋步与统计，不得编造新坐标，不得断言对手使用了AI；可提及高质量棋步占比，但不得给出数据外的精确胜率或评分。\n\n$facts"
        try {
            val ctx = currentCoroutineContext()
            val run = llmRunner.generate(
                spec = model,
                system = "你是本地离线五子棋复盘助手，只能引用提供的真实历史棋步评价数据，严禁编造坐标、胜率或AI使用结论。",
                prompt = prompt,
                maxTokens = 300,
                timeoutMs = 100_000L,
                threads = SystemMonitor.suggestedThreads(snapshot).coerceAtLeast(1),
                isCancelled = { !ctx.isActive }
            )
            val guarded = LlmGuard.sanitize(run.text, coords, percents, emptySet())
            val warn = if (guarded.warnings.isEmpty()) "" else "\n\n⚠ 数据约束器过滤：" + guarded.warnings.joinToString("；")
            report.copy(
                llmNarrative = guarded.text + warn,
                generatedBy = "${report.generatedBy} + ${model.displayName}（本地 llama.cpp，${run.elapsedMs}ms）"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report.copy(llmNarrative = "（本地模型总结生成失败：${e.message ?: "未知错误"}；以上为规则化复盘。）")
        }
    }

    private fun summarize(state: GameState, history: List<com.papergomoku.model.Move>, moves: List<MoveReview>, engineAny: Boolean): ReviewReport {
        val blackMoves = moves.filter { it.moverColor == GameState.BLACK && it.grade != "不计" }
        val whiteMoves = moves.filter { it.moverColor == GameState.WHITE && it.grade != "不计" }
        fun good(m: List<MoveReview>) = m.count { it.grade.startsWith("最佳") || it.grade.startsWith("极佳") || it.grade.startsWith("优秀") || it.grade.startsWith("好棋") || it.grade.startsWith("制胜") }
        fun excellent(m: List<MoveReview>) = m.count { it.grade.startsWith("最佳") || it.grade.startsWith("极佳") || it.grade.startsWith("优秀") || it.grade.startsWith("制胜") }
        fun mistakes(m: List<MoveReview>) = m.count { it.grade.startsWith("失误") || it.grade.startsWith("严重失误") || it.grade.startsWith("可疑") || it.grade.startsWith("错失") }
        val accBlack = if (blackMoves.isNotEmpty()) good(blackMoves) * 100.0 / blackMoves.size else null
        val accWhite = if (whiteMoves.isNotEmpty()) good(whiteMoves) * 100.0 / whiteMoves.size else null
        fun fmtAcc(acc: Double?) = acc?.let { String.format(Locale.US, "%.0f%%", it) } ?: "暂无有效样本"
        fun sideSummary(color: Int, m: List<MoveReview>, acc: Double?): String {
            if (m.isEmpty()) return "${GameState.colorName(color)}：无有效评价棋步"
            val gradeCounts = m.groupingBy { normalizeGrade(it.grade) }.eachCount().entries.joinToString("、") { "${it.key} ${it.value}" }
            val best = m.firstOrNull { it.grade.startsWith("最佳") || it.grade.startsWith("极佳") || it.grade.startsWith("优秀") || it.grade.startsWith("制胜") }
            val worst = m.firstOrNull { it.grade.startsWith("严重失误") || it.grade.startsWith("错失胜机") || it.grade.startsWith("失误") }
            return "${GameState.colorName(color)}：${m.size} 手有效评价，高质量棋步占比 ${fmtAcc(acc)}（$gradeCounts）；" +
                "最佳棋步：${best?.let { "${it.coord}（${it.grade}）" } ?: "未识别到明显高光"}；" +
                "主要问题：${worst?.let { "${it.coord}（${it.grade}）" } ?: "未识别到明显失误"}"
        }
        val bestMoves = moves.filter {
            it.grade.startsWith("最佳") || it.grade.startsWith("极佳") || it.grade.startsWith("优秀") || it.grade.startsWith("制胜")
        }.take(5)
        val keyMistakes = moves.filter {
            it.grade.startsWith("严重失误") || it.grade.startsWith("失误") || it.grade.startsWith("可疑")
        }.take(6)
        val missedWins = moves.filter { it.grade.startsWith("错失胜机") }.take(6)
        val turningPoints = (keyMistakes + missedWins).distinctBy { it.index }
            .sortedWith(compareBy<MoveReview> { severity(it.grade) }.thenBy { it.index }).take(5)
            .sortedBy { it.index }
        val shortGame = moves.size < 8
        val overall = buildString {
            append("共 ${history.size} 手（${state.cols}×${state.rows}），有效逐步评价 ${moves.count { it.grade != "不计" }} 手。")
            if (shortGame) append("对局过短（少于 8 手），整盘评价可信度低。")
            append("黑棋高质量棋步占比 ${fmtAcc(accBlack)}，白棋 ${fmtAcc(accWhite)}。")
            if (!engineAny) append("本次未能调用专业引擎，仅依据确定性棋型初筛，评价可信度低。")
            else append("评价依据：每一手均重新重建当时局面，再用确定性棋型 + Rapfi 短预算真实搜索比较；高质量棋步占比仅表示与引擎首选一致或达到战术好棋的比例，不等同于精确评分或真人段位。")
        }
        val tactics = buildString {
            val finalTac = ThreatDetector.analyze(state.cols, state.rows, history, state.toMove)
            val bestCount = moves.count { it.grade.startsWith("极佳") || it.grade.startsWith("好棋") }
            append("整盘识别到明显的成五/活四/活三/双威胁评价：${bestCount} 手好棋或极佳；")
            append("终局棋型：").append(finalTac.describeFor(GameState.BLACK)).append("；").append(finalTac.describeFor(GameState.WHITE)).append("。")
        }
        val suggestions = buildString {
            val list = ArrayList<String>()
            if (missedWins.isNotEmpty()) list.add("出现 ${missedWins.size} 次错失立即成五：落子前先用 5 秒检查自己是否有直接成五点")
            if (moves.any { it.grade == "严重失误" }) list.add("出现漏防对手立即成五的情况：每次对手落子后先找对手的成五点/活四，再考虑进攻")
            if (moves.count { it.grade == "普通" } > moves.count { it.grade.startsWith("优秀") || it.grade.startsWith("好棋") || it.grade.startsWith("极佳") }) {
                list.add("较多棋步未命中引擎首选：优先占天元/扩展活二，减少远离主战场的落子")
            }
            if (list.isEmpty()) list.add("整体落子质量较稳：继续保持先检查强制威胁，再比较候选点")
            list.joinToString("；") { "• $it" }.ifEmpty { "• 样本不足，建议下满 8 手后再复盘" }
        }
        val opponentAssessment = buildString {
            append("基于实际走法统计——黑棋：${blackMoves.size} 手，优良 ${good(blackMoves)} 手，失误/错失 ${mistakes(blackMoves)} 手；")
            append("白棋：${whiteMoves.size} 手，优良 ${good(whiteMoves)} 手，失误/错失 ${mistakes(whiteMoves)} 手。")
            if (shortGame) append("棋局过短，降低评价可信度。")
            append("以上仅评价这盘棋的实际表现，不能据此断言对手是否使用 AI。")
        }
        return ReviewReport(
            cols = state.cols, rows = state.rows, totalMoves = history.size, moves = moves,
            overall = overall,
            blackSummary = sideSummary(GameState.BLACK, blackMoves, accBlack),
            whiteSummary = sideSummary(GameState.WHITE, whiteMoves, accWhite),
            bestMoves = bestMoves, keyMistakes = keyMistakes, turningPoints = turningPoints,
            missedWins = missedWins, tacticsSummary = tactics, suggestions = suggestions,
            opponentAssessment = opponentAssessment,
            engineUsed = engineAny, accuracyBlack = accBlack, accuracyWhite = accWhite
        )
    }

    private fun normalizeGrade(grade: String): String = when {
        grade.startsWith("极佳") -> "极佳"
        grade.startsWith("优秀") -> "优秀"
        grade.startsWith("好棋") -> "好棋"
        grade.startsWith("错失胜机") -> "错失胜机"
        grade.startsWith("严重失误") -> "严重失误"
        grade.startsWith("失误") -> "失误"
        grade.startsWith("可疑") -> "可疑"
        grade.startsWith("普通") -> "普通"
        else -> grade.substringBefore("（")
    }

    private fun severity(grade: String): Int = when {
        grade.startsWith("错失胜机") -> 0
        grade.startsWith("严重失误") -> 1
        grade.startsWith("失误") -> 2
        else -> 3
    }

    private fun buildFacts(r: ReviewReport): String {
        val sb = StringBuilder()
        sb.append("棋盘 ${r.cols}×${r.rows}，共 ${r.totalMoves} 手，引擎参与=${r.engineUsed}。\n")
        sb.append("总体：${r.overall}\n黑方：${r.blackSummary}\n白方：${r.whiteSummary}\n")
        sb.append("关键棋步：\n")
        for (m in r.turningPoints) sb.append("第 ${m.index + 1} 手 ${GameState.colorName(m.moverColor)} ${m.coord} [${m.grade}] ${m.summary}\n")
        sb.append("最佳棋步：").append(r.bestMoves.joinToString("、") { "第${it.index + 1}手 ${GameState.colorName(it.moverColor)} ${it.coord}" }.ifEmpty { "无" }).append("\n")
        sb.append("关键失误：").append(r.keyMistakes.joinToString("、") { "第${it.index + 1}手 ${GameState.colorName(it.moverColor)} ${it.coord} ${it.grade}" }.ifEmpty { "无" }).append("\n")
        sb.append("错失胜机：").append(r.missedWins.joinToString("、") { "第${it.index + 1}手 ${GameState.colorName(it.moverColor)} ${it.coord}" }.ifEmpty { "无" }).append("\n")
        sb.append("战术：${r.tacticsSummary}\n对手评价限制：${r.opponentAssessment}\n")
        return sb.toString()
    }
}