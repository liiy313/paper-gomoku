package com.papergomoku.v3.chat

import com.papergomoku.engine.Recommendation
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

data class HomeInsightItem(
    val tag: String,
    val text: String,
)

/** 棋盘下方 AI 长条自动轮播的三条简报：当前局势 / 对方心理（明确推测）/ 胜率（引擎粗估或诚实缺省）。 */
data class HomeInsight(
    val items: List<HomeInsightItem>,
)

object HomeInsightBuilder {
    fun build(
        state: GameState,
        tier: AnalysisTier,
        myColor: Int,
        recommendation: Recommendation?,
        aiBusy: Boolean,
    ): HomeInsight {
        val history = state.history
        val last = history.lastOrNull()
        val win = state.findWinLine()
        val situation = when {
            win != null -> {
                val winner = win.firstOrNull()?.color ?: GameState.BLACK
                "已出现五连，${GameState.colorName(winner)}获胜；共 ${history.size} 手。"
            }
            history.isEmpty() -> "空棋盘，等待选择执棋方或录入第一手。"
            aiBusy -> "AI 正在按「${tier.label}」档计算应手，已下 ${history.size} 手。"
            last != null && recommendation != null &&
                recommendation.x == last.x && recommendation.y == last.y &&
                recommendation.color == last.color -> {
                val eval = recommendation.evalText?.let { "，Rapfi 评估 $it" } ?: ""
                "第 ${history.size} 手：${GameState.colorName(last.color)}刚落在 ${Coord.name(last.x, last.y)}$eval。"
            }
            recommendation != null -> {
                val lastPart = last?.let { "；上一手 ${GameState.colorName(it.color)}${Coord.name(it.x, it.y)}" } ?: ""
                "第 ${history.size} 手$lastPart；Rapfi 建议 ${recommendation.coord}（${GameState.colorName(recommendation.color)}）。"
            }
            last != null -> "第 ${history.size} 手：${GameState.colorName(last.color)}落在 ${Coord.name(last.x, last.y)}，等待引擎评估。"
            else -> "第 ${history.size} 手，等待落子。"
        }

        val opponentColor = if (myColor == GameState.BLACK || myColor == GameState.WHITE) {
            GameState.opponent(myColor)
        } else {
            last?.let { GameState.opponent(it.color) } ?: GameState.WHITE
        }
        val lastOpponentMove = history.lastOrNull { it.color == opponentColor }
        val mind = when {
            win != null -> "推测：胜负已定，对手此时更可能准备重开一局。"
            lastOpponentMove == null -> "推测：对手尚未落子，意图还不明确。"
            recommendation == null -> {
                "推测：对手在 ${Coord.name(lastOpponentMove.x, lastOpponentMove.y)} 落子，可能在试探你的应手。"
            }
            else -> {
                val d = abs(lastOpponentMove.x - recommendation.x) + abs(lastOpponentMove.y - recommendation.y)
                val where = Coord.name(lastOpponentMove.x, lastOpponentMove.y)
                when {
                    d <= 1 -> "推测：对手在 $where 贴近引擎推荐点落子，可能已察觉这条线的威胁并尝试封堵。"
                    d <= 3 -> "推测：对手在 $where 落子，可能在试探这一带，或准备做二连/三连。"
                    else -> "推测：对手落子 $where 偏离引擎关注区，可能在另一侧布局或故意试探你的反应。"
                }
            }
        }

        val winRate = buildWinRate(state, recommendation, myColor)
        return HomeInsight(
            listOf(
                HomeInsightItem("当前局势", situation),
                HomeInsightItem("对方心理 · 推测", mind),
                HomeInsightItem("胜率 · 引擎粗估", winRate),
            )
        )
    }

    private fun buildWinRate(
        state: GameState,
        recommendation: Recommendation?,
        myColor: Int,
    ): String {
        val win = state.findWinLine()
        if (win != null) {
            val winner = win.firstOrNull()?.color ?: GameState.BLACK
            if (myColor == GameState.BLACK || myColor == GameState.WHITE) {
                return if (winner == myColor) "AI 已形成五连：按终局结果计为 100%。" else "对手已形成五连：按终局结果计为 0%。"
            }
            return "胜负已定：${GameState.colorName(winner)}获胜。"
        }
        val score = recommendation?.evalScore
        if (score == null) {
            return "暂无 Rapfi 评估值，AI 不编造百分比；先落子或等待引擎返回评估。"
        }
        // 透明说明：这不是经过校准的博弈论胜率，仅把 Rapfi 原始评估用 Logistic 粗略映射。
        val probability = (1.0 / (1.0 + exp(-score / 300.0))).coerceIn(0.02, 0.98)
        val percent = (probability * 100).roundToInt()
        val raw = recommendation.evalText ?: "%+.0f".format(score)
        return "AI 胜率约 $percent% · 由 Rapfi 评估 $raw 粗略换算，并非校准概率。"
    }
}