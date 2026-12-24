package com.papergomoku.service

import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineException
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.MoveReview
import com.papergomoku.model.Strength
import com.papergomoku.model.TacticalAnalysis
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.ThreatKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * 单步棋评价器（实时对手评价 + 完整复盘共用）。
 * 硬性规则：评价第 index 手时，一定重新构造「该手落下之前」的历史局面，绝不用最终棋盘倒推。
 * 评分依据分两层：
 *  1. 确定性棋型：是否立即成五、是否漏防对手成五点、是否阻止活四等；
 *  2. 如果主力引擎可用，再比较该手是否命中 Rapfi 在历史局面下的首选（短预算真实搜索）。
 * 不声称精确评分损失；语言模型不参与单步评分。
 */
class MoveEvaluator(
    private val engine: GomokuEngine?,
    private val engineReady: Boolean = engine != null
) {
    suspend fun evaluate(
        cols: Int,
        rows: Int,
        history: List<Move>,
        index: Int,
        budgetMs: Long = 300L,
        allowEngine: Boolean = true
    ): MoveReview {
        if (index !in history.indices) throw IllegalArgumentException("历史棋步索引越界")
        val move = history[index]
        val mover = move.color
        val opponent = GameState.opponent(mover)
        val before = history.subList(0, index).toList()
        val preState = GameState(cols, rows)
        for (m in before) preState.place(m.x, m.y, m.color)
        val preWin = preState.findWinLine()
        if (preWin != null) {
            return MoveReview(
                index, mover, move.x, move.y,
                grade = "不计",
                summary = "此前已出现五连，此手之后的落子不计入棋力评价",
                note = "历史局面已重建：第 ${index + 1} 手前已有五连"
            )
        }
        val afterWin = ThreatDetector.isWinningMove(cols, rows, before, move.x, move.y, mover)
        if (afterWin) {
            return MoveReview(
                index, mover, move.x, move.y,
                grade = "优秀",
                summary = "把握立即成五的机会，直接形成五连",
                note = "历史局面已重建：第 ${index + 1} 手前共 $index 颗棋子；判定依据：真实棋盘连子计算"
            )
        }
        val tacticalBefore = ThreatDetector.analyze(cols, rows, before, mover)
        val ownWins = tacticalBefore.side(mover).immediateWinPoints
        val oppWins = tacticalBefore.side(opponent).immediateWinPoints
        val oppDanger = tacticalBefore.side(opponent).openFourCreationPoints
        val played = move.x to move.y
        val playedInfo = ThreatDetector.classifyPlacement(cols, rows, before, move.x, move.y, mover)
        val engineBest: com.papergomoku.engine.Recommendation? = if (allowEngine && engineReady && engine != null) {
            try {
                engine.analyze(
                    AnalysisRequest(
                        cols, rows, before, mover, Strength.EASY,
                        timeBudgetMs = budgetMs, maxDepthOverride = 10
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException()
                null
            }
        } else null

        val bestCoord = engineBest?.coord
        val bestEval = engineBest?.evalText
        val noteRebuilt = "历史局面已重建：第 ${index + 1} 手前共 $index 颗棋子"

        // 1) 错失立即成五
        if (ownWins.isNotEmpty() && played !in ownWins) {
            return MoveReview(
                index, mover, move.x, move.y,
                grade = "错失胜机",
                summary = "当时可直接成五（${ownWins.take(3).joinToString("、") { Coord.name(it.first, it.second) }}），但未选择立即取胜点" +
                    (bestCoord?.let { "；引擎首选 $it" } ?: ""),
                engineBestX = engineBest?.x, engineBestY = engineBest?.y,
                engineBestCoord = bestCoord, evalText = bestEval,
                note = "$noteRebuilt；判定依据：重建局面的成五点计算" + if (engineBest == null) "（引擎未参与）" else " + Rapfi 短搜索"
            )
        }
        // 2) 漏防对手立即成五
        if (oppWins.isNotEmpty() && played !in oppWins) {
            return MoveReview(
                index, mover, move.x, move.y,
                grade = "严重失误",
                summary = "对手下一点可在 ${oppWins.take(3).joinToString("、") { Coord.name(it.first, it.second) }} 成五，此手没有封堵" +
                    (bestCoord?.let { "；引擎首选 $it" } ?: ""),
                engineBestX = engineBest?.x, engineBestY = engineBest?.y,
                engineBestCoord = bestCoord, evalText = bestEval,
                note = "$noteRebuilt；判定依据：重建局面的对手成五点计算" + if (engineBest == null) "（引擎未参与）" else " + Rapfi 短搜索"
            )
        }

        if (engineBest != null) {
            val enginesMatched = played.first == engineBest.x && played.second == engineBest.y
            val grade: String
            val summary: String
            when {
                enginesMatched -> {
                    val kind = playedInfo.kind
                    if (kind == ThreatKind.DOUBLE_FOUR || kind == ThreatKind.DOUBLE_THREE || kind == ThreatKind.FOUR_THREE || kind == ThreatKind.OPEN_FOUR) {
                        grade = "极佳"
                        summary = "与重建局面下 Rapfi 的首选一致，并在棋型上形成${kind.label}"
                    } else {
                        grade = "优秀"
                        summary = "与重建局面下 Rapfi 的首选一致" + (kind?.let { "，落子后形成${it.label}" } ?: "")
                    }
                }
                played in oppWins -> {
                    // 走到这里说明 oppWins 非空且命中封堵，同时引擎有不同首选（可能是己方更快取胜或双防）
                    grade = "好棋"
                    summary = "封堵了对手的立即成五点；Rapfi 更偏好 $bestCoord"
                }
                pressedDefense(played, oppDanger) -> {
                    grade = "好棋"
                    summary = "阻止了对手下一手形成活四；Rapfi 首选为 $bestCoord"
                }
                playedInfo.kind != null && playedInfo.kind != ThreatKind.SLEEP_THREE -> {
                    grade = "好棋"
                    summary = "落子形成${playedInfo.kind!!.label}，但未命中 Rapfi 首选 $bestCoord"
                }
                tacticalBefore.mustBlock.isNotEmpty() -> {
                    grade = "失误"
                    summary = "当时有必须处理的立即威胁，Rapfi 首选 $bestCoord，此手既未命中首选也未形成有效反击"
                }
                else -> {
                    grade = "普通"
                    summary = "与 Rapfi 首选 $bestCoord 不同；本评价只比较是否命中首选，不声称精确评分损失"
                }
            }
            return MoveReview(
                index, mover, move.x, move.y,
                grade = grade, summary = summary,
                engineBestX = engineBest.x, engineBestY = engineBest.y,
                engineBestCoord = bestCoord, evalText = bestEval,
                note = "$noteRebuilt；判定依据：确定性棋型 + Rapfi 在重建局面下的真实短搜索（预算 $budgetMs ms）；未量化精确评分差"
            )
        }

        // 3) 引擎未参与/失败：只用确定性棋型给出保守评价，明确标注
        val grade: String
        val summary: String
        when {
            played in oppWins -> { grade = "好棋"; summary = "封堵了对手的立即成五点（引擎未参与，仅棋型初筛）" }
            played in oppDanger -> { grade = "好棋"; summary = "阻止了对手下一手形成活四（引擎未参与，仅棋型初筛）" }
            playedInfo.kind != null && playedInfo.kind != ThreatKind.SLEEP_THREE -> {
                grade = "好棋"; summary = "落子形成${playedInfo.kind!!.label}（引擎未参与，仅棋型初筛）"
            }
            else -> { grade = "普通"; summary = "仅完成棋型初筛，未调用引擎；该手的具体质量无法进一步判断" }
        }
        return MoveReview(
            index, mover, move.x, move.y,
            grade = grade, summary = summary,
            note = "$noteRebuilt；判定依据：确定性棋型初筛（引擎未参与，不代表引擎评价）"
        )
    }

    private fun pressedDefense(played: Pair<Int, Int>, danger: List<Pair<Int, Int>>): Boolean =
        danger.any { it == played }
}