package com.papergomoku.service

import com.papergomoku.model.CoachReport
import com.papergomoku.model.GameState
import com.papergomoku.model.MoveReview
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ReviewReport

/**
 * 同一应用进程内的只读/轻量会话存储，供独立「AI 战局分析」「教练」「复盘」「引擎模型」页面读取。
 * 不持久化大对象到磁盘；主界面每次棋盘变化都会更新 boardSnapshot。
 */
object ProStore {
    @Volatile var boardSnapshot: String? = null
    @Volatile var result: ProAnalysisResult? = null
    @Volatile var liveReview: MoveReview? = null
    @Volatile var liveReviewLabel: String = ""
    @Volatile var coach: CoachReport? = null
    @Volatile var review: ReviewReport? = null
    @Volatile var pendingFocus: Pair<Int, Int>? = null

    fun state(): GameState? = GameState.deserialize(boardSnapshot)

    fun updateBoard(state: GameState) {
        boardSnapshot = state.serialize()
    }

    fun clearAnalysisForBoardChange() {
        result = null
        liveReview = null
        liveReviewLabel = ""
        coach = null
        review = null
    }
}