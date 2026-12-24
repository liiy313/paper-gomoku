package com.papergomoku.model

import kotlin.math.exp
import kotlin.math.roundToInt

/** 一个真实参与（或被明确标记不适用/不可用）的专业引擎意见。 */
data class EngineOpinion(
    val engineId: String,
    val engineName: String,
    val engineVersion: String,
    val role: String,
    val compatible: Boolean,
    val available: Boolean,
    val x: Int? = null,
    val y: Int? = null,
    val evalScore: Double? = null,
    val evalText: String? = null,
    val depth: Int? = null,
    val nodes: Long? = null,
    val speed: Long? = null,
    val elapsedMs: Long? = null,
    val note: String = ""
) {
    val coord: String? get() = if (x != null && y != null) Coord.name(x, y) else null
}

data class CandidateInfo(
    val x: Int,
    val y: Int,
    val rank: Int,
    val color: Int,
    val sources: List<String>,
    val evalText: String? = null,
    val score: Double? = null,
    val depth: Int? = null,
    val nodes: Long? = null,
    val explanation: String,
    val fromEngine: Boolean = true
) {
    val coord: String get() = Coord.name(x, y)
}

/**
 * 胜率区间估算。未经过自对弈校准前 calibrated=false，UI 必须显示「未校准·低可信度」，
 * 不把引擎评分直接包装成精确百分比。
 */
data class WinRateEstimate(
    val blackLow: Int,
    val blackHigh: Int,
    val whiteLow: Int,
    val whiteHigh: Int,
    val leader: Int?,
    val confidence: String,
    val calibrated: Boolean,
    val basis: String
) {
    fun shortText(): String {
        val leaderText = when (leader) {
            GameState.BLACK -> "黑方倾向"
            GameState.WHITE -> "白方倾向"
            else -> "接近均势"
        }.let { if (leader == null) "倾向不明" else it }
        val cal = if (calibrated) "已校准" else "未校准估算·低可信度"
        return "黑方 $blackLow%–$blackHigh% · 白方 $whiteLow%–$whiteHigh% · $leaderText（$cal）"
    }
}

object WinRateEstimator {
    /**
     * @param evalScore 主力引擎评分（正数=分析方占优，负数=对方占优；来自 Rapfi 的真实 Eval 文本解析）
     * @param analyzingColor 分析方
     * @param tactical 棋型扫描结果（只用于边界约束，不单独产生数字）
     *
     * 重要：当前版本没有在目标手机/各棋盘尺寸上完成自对弈校准，因此只给出保守区间并强制标记未校准。
     * 若没有真实引擎评分，直接返回 null，不猜测。
     */
    fun estimate(
        evalScore: Double?,
        analyzingColor: Int,
        tactical: TacticalAnalysis?
    ): WinRateEstimate? {
        if (evalScore == null || evalScore.isNaN()) return null
        val pSide = when {
            evalScore >= 900_000.0 -> 0.97
            evalScore <= -900_000.0 -> 0.03
            else -> {
                val logistic = 1.0 / (1.0 + exp(-evalScore / 350.0))
                // 棋型只做明显边界约束：已有立即成五点 / 对手有两个以上成五点
                var p = logistic
                val own = tactical?.side(analyzingColor)
                val opp = tactical?.side(GameState.opponent(analyzingColor))
                if (own?.immediateWinPoints?.isNotEmpty() == true) p = maxOf(p, 0.88)
                if ((opp?.immediateWinPoints?.size ?: 0) >= 2) p = minOf(p, 0.12)
                p
            }
        }.coerceIn(0.03, 0.97)
        val pBlack = if (analyzingColor == GameState.BLACK) pSide else 1.0 - pSide
        val half = 12.0 / 100.0
        val blackLow = ((pBlack - half) * 100).coerceIn(2.0, 96.0).roundToInt()
        val blackHigh = ((pBlack + half) * 100).coerceIn(4.0, 98.0).roundToInt()
        val whiteLow = (100 - blackHigh).coerceAtLeast(2)
        val whiteHigh = (100 - blackLow).coerceAtMost(98)
        val leader = when {
            blackLow > whiteHigh -> GameState.BLACK
            whiteLow > blackHigh -> GameState.WHITE
            else -> null
        }
        return WinRateEstimate(
            blackLow = blackLow,
            blackHigh = blackHigh,
            whiteLow = whiteLow,
            whiteHigh = whiteHigh,
            leader = leader,
            confidence = "低（未校准）",
            calibrated = false,
            basis = "仅根据 Rapfi 真实评分（${formatScore(evalScore)}）与棋型边界得到的区间估算；尚未收集各棋盘尺寸的自对弈校准数据，不是精确预测。"
        )
    }

    private fun formatScore(score: Double): String {
        if (score >= 900_000.0) return "必胜级 +M"
        if (score <= -900_000.0) return "必败级 -M"
        return String.format(java.util.Locale.US, "%.0f", score)
    }
}

data class LlmOpinion(
    val role: String,
    val modelId: String,
    val modelName: String,
    val available: Boolean,
    val text: String = "",
    val elapsedMs: Long? = null,
    val tokensPerSec: Double? = null,
    val warnings: List<String> = emptyList(),
    val error: String? = null
)

data class ProAnalysisResult(
    val id: Long,
    val cols: Int,
    val rows: Int,
    val analyzingColor: Int,
    val tier: AnalysisTier,
    val createdAt: Long,
    val candidates: List<CandidateInfo>,
    val engineOpinions: List<EngineOpinion>,
    val divergence: Boolean,
    val divergenceNote: String,
    val verificationNotes: List<String>,
    val threats: TacticalAnalysis,
    val advantageColor: Int?,
    val advantageText: String,
    val evalText: String?,
    val winRate: WinRateEstimate?,
    val llmOpinions: List<LlmOpinion>,
    val stageNotes: List<String>,
    val elapsedMsTotal: Long,
    val resourceNote: String,
    val partial: Boolean = false,
    val cancelled: Boolean = false
) {
    val best: CandidateInfo? get() = candidates.minByOrNull { it.rank }
}

data class MoveReview(
    val index: Int,
    val moverColor: Int,
    val x: Int,
    val y: Int,
    val grade: String,
    val summary: String,
    val engineBestX: Int? = null,
    val engineBestY: Int? = null,
    val engineBestCoord: String? = null,
    val evalText: String? = null,
    val note: String = ""
) {
    val coord: String get() = Coord.name(x, y)
}

data class ReviewReport(
    val cols: Int,
    val rows: Int,
    val totalMoves: Int,
    val moves: List<MoveReview>,
    val overall: String,
    val blackSummary: String,
    val whiteSummary: String,
    val bestMoves: List<MoveReview>,
    val keyMistakes: List<MoveReview>,
    val turningPoints: List<MoveReview>,
    val missedWins: List<MoveReview>,
    val tacticsSummary: String,
    val suggestions: String,
    val opponentAssessment: String,
    val engineUsed: Boolean,
    val accuracyBlack: Double?,
    val accuracyWhite: Double?,
    val llmNarrative: String? = null,
    val generatedBy: String = "专业引擎逐步重建历史局面" + if (llmNarrative != null) " + 本地语言模型" else ""
)

data class CoachReport(
    val text: String,
    val generatedBy: String,
    val createdAt: Long
)