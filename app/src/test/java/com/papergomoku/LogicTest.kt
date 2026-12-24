package com.papergomoku

import com.papergomoku.engine.AnalysisWindow
import com.papergomoku.engine.RapfiPlanner
import com.papergomoku.engine.WindowResult
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    @Test
    fun coordinateLabelsFollowExcelStyle() {
        assertEquals("A", Coord.columnLabel(0))
        assertEquals("H", Coord.columnLabel(7))
        assertEquals("Z", Coord.columnLabel(25))
        assertEquals("AA", Coord.columnLabel(26))
        assertEquals("AN", Coord.columnLabel(39))
        assertEquals("H8", Coord.name(7, 7))
        assertEquals("AN40", Coord.name(39, 39))
    }

    @Test
    fun placeUndoRemoveAndRoundTrip() {
        val state = GameState(12, 18)
        state.entryColor = GameState.WHITE
        state.toMove = GameState.WHITE
        state.strength = Strength.STRONG
        assertTrue(state.place(0, 0, GameState.BLACK))
        assertTrue(state.place(11, 17, GameState.WHITE))
        assertTrue(state.place(5, 5, GameState.BLACK))
        assertFalse(state.place(5, 5, GameState.WHITE))
        assertFalse(state.place(12, 0, GameState.BLACK))

        assertTrue(state.removeAt(0, 0))
        assertEquals(2, state.history.size)
        assertEquals(GameState.EMPTY, state.stoneAt(0, 0))
        assertEquals(GameState.WHITE, state.stoneAt(11, 17))

        val restored = GameState.deserialize(state.serialize())
        assertNotNull(restored)
        assertEquals(12, restored!!.cols)
        assertEquals(18, restored.rows)
        assertEquals(GameState.WHITE, restored.entryColor)
        assertEquals(GameState.WHITE, restored.toMove)
        assertEquals(Strength.STRONG, restored.strength)
        assertEquals(2, restored.history.size)
        assertEquals(GameState.WHITE, restored.stoneAt(11, 17))

        restored.undo()
        assertEquals(1, restored.history.size)
        restored.clear()
        assertEquals(0, restored.history.size)
    }

    @Test
    fun winDetectionHandlesFourDirectionsAndOverline() {
        val state = GameState(15, 15)
        for (x in 3..7) state.place(x, 4, GameState.BLACK)
        val win = state.findWinLine()
        assertNotNull(win)
        assertEquals(5, win!!.size)

        val vertical = GameState(15, 15)
        for (y in 0..5) vertical.place(10, y, GameState.WHITE)
        assertEquals(6, vertical.findWinLine()!!.size)

        val diag = GameState(15, 15)
        for (i in 0..4) diag.place(2 + i, 2 + i, GameState.BLACK)
        assertEquals(5, diag.findWinLine()!!.size)

        val antiDiag = GameState(15, 15)
        for (i in 0..4) antiDiag.place(10 - i, 1 + i, GameState.WHITE)
        assertEquals(5, antiDiag.findWinLine()!!.size)

        val almost = GameState(15, 15)
        for (i in 0..3) almost.place(2 + i, 9, GameState.BLACK)
        assertNull(almost.findWinLine())
    }

    @Test
    fun windowsForRectanglesWithin22UseSingleExactCarrier() {
        val w12x18 = RapfiPlanner.buildWindows(12, 18, emptyList())
        assertEquals(1, w12x18.size)
        assertEquals(AnalysisWindow(0, 0, 12, 18), w12x18[0])
        assertEquals(18, RapfiPlanner.carrierSize(w12x18[0]))
        assertEquals(18 * 18 - 12 * 18, RapfiPlanner.paddingTokens(w12x18[0]).size)

        val w20 = RapfiPlanner.buildWindows(20, 20, emptyList())
        assertEquals(1, w20.size)
        assertEquals(20, w20[0].width)
        assertEquals(20, w20[0].height)
        assertTrue(RapfiPlanner.paddingTokens(w20[0]).isEmpty())

        // A non-square 5x22 board: carrier 22x22, only 5x22 valid
        val w5x22 = RapfiPlanner.buildWindows(5, 22, emptyList())
        assertEquals(1, w5x22.size)
        assertEquals(22, RapfiPlanner.carrierSize(w5x22[0]))
        assertEquals(22 * 22 - 5 * 22, RapfiPlanner.paddingTokens(w5x22[0]).size)
        val padding = RapfiPlanner.paddingTokens(w5x22[0]).map { it.split(",").map(String::toInt) }
        assertTrue(padding.all { (x, _) -> x >= 5 })
        assertTrue(padding.none { (x, y) -> x < 5 && y < 22 })
    }

    @Test
    fun windowsForLargeBoardsTileWithFourOverlap() {
        val w40 = RapfiPlanner.buildWindows(
            40, 40,
            listOf(
                com.papergomoku.model.Move(0, 0, 1), com.papergomoku.model.Move(39, 0, 2),
                com.papergomoku.model.Move(0, 39, 1), com.papergomoku.model.Move(39, 39, 2)
            )
        )
        assertEquals(4, w40.size)
        assertTrue(w40.all { it.width == 22 && it.height == 22 })
        assertEquals(setOf(0, 18), w40.map { it.x0 }.toSet())
        assertEquals(setOf(0, 18), w40.map { it.y0 }.toSet())

        // 5x40 only splits along y, preserving width 5
        val w5x40 = RapfiPlanner.buildWindows(
            5, 40,
            listOf(com.papergomoku.model.Move(2, 5, 1), com.papergomoku.model.Move(2, 38, 2))
        )
        assertEquals(2, w5x40.size)
        assertTrue(w5x40.all { it.x0 == 0 && it.width == 5 && it.height == 22 })
        assertEquals(listOf(0, 18), w5x40.map { it.y0 })
        assertFalse(w5x40[0].contains(2, 38))
        assertTrue(w5x40[1].contains(2, 38))
        // Any five-in-a-row crossing y=16..20 lies fully in window 1; y=18..22 lies fully in window 2
        assertTrue(w5x40[0].contains(2, 21))
        assertTrue(w5x40[1].contains(2, 18))
    }

    @Test
    fun emptyLargeBoardGetsCenteredWindow() {
        val windows = RapfiPlanner.buildWindows(30, 30, emptyList())
        assertEquals(1, windows.size)
        assertEquals(AnalysisWindow(4, 4, 22, 22), windows[0])
    }

    @Test
    fun boardTokensMapToLocalCoordinatesAndPreserveFlags() {
        val window = AnalysisWindow(18, 0, 22, 22)
        val stones = listOf(
            com.papergomoku.model.Move(0, 0, 1),   // outside x
            com.papergomoku.model.Move(20, 3, 2),  // inside, first inside -> SELF (white)
            com.papergomoku.model.Move(21, 4, 1)   // inside, black -> OPPO
        )
        // 最后一手是黑棋，默认轮到白棋；分析白棋不需要 PASS
        val whiteToMove = RapfiPlanner.windowBoardTokens(window, stones, GameState.WHITE)
        assertEquals(listOf("2,3,1", "3,4,2"), whiteToMove)
        // 要分析黑棋时必须追加白方 PASS 翻转行棋方
        val blackToMove = RapfiPlanner.windowBoardTokens(window, stones, GameState.BLACK)
        assertEquals(listOf("2,3,1", "3,4,2", "-1,-1,1"), blackToMove)

        // 空盘：黑棋默认行棋；白棋需一条 OPPO PASS
        assertEquals(emptyList<String>(), RapfiPlanner.windowBoardTokens(window, emptyList(), GameState.BLACK))
        assertEquals(listOf("-1,-1,2"), RapfiPlanner.windowBoardTokens(window, emptyList(), GameState.WHITE))

        // 四颗黑棋（全部 SELF）：默认轮到白棋；分析黑棋需要 OPPO PASS
        val fourBlack = (3..6).map { com.papergomoku.model.Move(it, 7, GameState.BLACK) }
        val fourWindow = AnalysisWindow(0, 0, 15, 15)
        assertEquals(
            listOf("3,7,1", "4,7,1", "5,7,1", "6,7,1", "-1,-1,2"),
            RapfiPlanner.windowBoardTokens(fourWindow, fourBlack, GameState.BLACK)
        )
        assertEquals(
            listOf("3,7,1", "4,7,1", "5,7,1", "6,7,1"),
            RapfiPlanner.windowBoardTokens(fourWindow, fourBlack, GameState.WHITE)
        )
    }

    @Test
    fun evalParsingAndSelectionRejectInvalidCandidates() {
        assertEquals(499.0, RapfiPlanner.parseEvalValue("499"), 0.001)
        assertEquals(-123.5, RapfiPlanner.parseEvalValue("-123.5"), 0.001)
        assertEquals(985_000.0, RapfiPlanner.parseEvalValue("+M15"), 0.001)
        assertEquals(-987_000.0, RapfiPlanner.parseEvalValue("-M13"), 0.001)
        val parsed = RapfiPlanner.parseEval(
            listOf(
                "MESSAGE Speed 316K | Depth 18-29 | Eval 499 | Node 378K | Time 1195ms",
                "MESSAGE Bestline G6 G9"
            )
        )
        assertEquals(499.0, parsed!!.first, 0.001)
        assertEquals("499", parsed.second)

        val w1 = AnalysisWindow(0, 0, 15, 15)
        val w2 = AnalysisWindow(0, 0, 15, 15)
        // Out of actual board (12x18 carrier check) and occupied cells must never be chosen
        val results = listOf(
            WindowResult(AnalysisWindow(0, 0, 12, 18), 12, 3, 5_000_000.0, null), // x=12 outside cols=12
            WindowResult(AnalysisWindow(0, 0, 12, 18), 3, 4, 5_000_000.0, null),  // occupied
            WindowResult(AnalysisWindow(0, 0, 12, 18), 4, 5, 120.0, "120"),
            WindowResult(AnalysisWindow(0, 0, 12, 18), 6, 7, 90.0, "90")
        )
        val best = RapfiPlanner.chooseBest(results, 12, 18, setOf(RapfiPlanner.key(3, 4)))
        assertNotNull(best)
        assertEquals(4, best!!.globalX)
        assertEquals(5, best.globalY)

        // Duplicate votes from overlapping windows provide a small bonus
        val overlapBest = RapfiPlanner.chooseBest(
            listOf(
                WindowResult(w1, 1, 1, 100.0, "100"),
                WindowResult(w2, 1, 1, 100.0, "100"),
                WindowResult(w2, 2, 2, 125.0, "125")
            ),
            15, 15, emptySet()
        )
        assertEquals(1, overlapBest!!.globalX)
        assertEquals(1, overlapBest.globalY)

        // No valid result -> null
        assertNull(
            RapfiPlanner.chooseBest(
                listOf(WindowResult(AnalysisWindow(0, 0, 15, 15), 20, 20, 1.0, null)),
                15, 15, emptySet()
            )
        )
    }

    @Test
    fun strengthTimeSplitsByWindowCount() {
        assertEquals(120L, Strength.EASY.perWindowTimeMs(4))
        assertEquals(1100L, Strength.STRONGEST.perWindowTimeMs(4))
        assertEquals(3500L, Strength.STRONGEST.perWindowTimeMs(1))
        assertEquals(550L, Strength.NORMAL.perWindowTimeMs(1))
    }
}