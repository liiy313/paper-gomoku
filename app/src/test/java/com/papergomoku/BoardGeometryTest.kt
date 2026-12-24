package com.papergomoku

import com.papergomoku.v3.match.BoardGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 棋盘纯坐标投影单元测试（JVM，不依赖模拟器/真机）：
 * 覆盖正方形/矩形、边界、缩放、拖动与焦点缩放后的往返精度。
 */
class BoardGeometryTest {

    private val sizes = listOf(5 to 5, 9 to 13, 12 to 18, 15 to 15, 19 to 19, 24 to 10, 40 to 40)

    @Test
    fun projectionRoundTripsEveryIntersectionOnRectangularAndWideBoards() {
        for ((cols, rows) in sizes) {
            val layout = BoardGeometry.layout(1080f, 1080f, cols, rows)
            assertTrue("baseCell > 0 for ${cols}x$rows", layout.baseCell > 0f)
            assertTrue("x spacing is square cell", abs((BoardGeometry.screenX(1f, layout) - BoardGeometry.screenX(0f, layout)) - layout.cell) < 0.01f)
            assertTrue("y spacing is square cell", abs((BoardGeometry.screenY(0f, layout) - BoardGeometry.screenY(1f, layout)) - layout.cell) < 0.01f)
            for (y in 0 until rows) {
                for (x in 0 until cols) {
                    val sx = BoardGeometry.screenX(x.toFloat(), layout)
                    val sy = BoardGeometry.screenY(y.toFloat(), layout)
                    assertTrue("x inside view ${cols}x$rows ($x,$y)", sx >= -0.01f && sx <= 1080.01f)
                    assertTrue("y inside view ${cols}x$rows ($x,$y)", sy >= -0.01f && sy <= 1080.01f)
                    val hit = BoardGeometry.hitTest(sx, sy, layout)
                    assertEquals("roundtrip ${cols}x$rows ($x,$y)", x to y, hit)
                }
            }
        }
    }

    @Test
    fun rectangularBoardUsesUniformCellSizeAndCorrectAspect() {
        val layout = BoardGeometry.layout(900f, 1200f, 12, 18)
        val gridW = 11 * layout.cell
        val gridH = 17 * layout.cell
        assertTrue(gridH > gridW)
        assertTrue(abs(gridW / gridH - 11f / 17f) < 0.001f)
        assertTrue(gridW < 900f && gridH < 1200f)
        assertNotNull(BoardGeometry.hitTest(BoardGeometry.screenX(0f, layout), BoardGeometry.screenY(0f, layout), layout))
        assertNotNull(BoardGeometry.hitTest(BoardGeometry.screenX(11f, layout), BoardGeometry.screenY(17f, layout), layout))
    }

    @Test
    fun hitTestRejectsOutsideAndMarginPointsWhileAcceptingPreciseNeighbors() {
        val layout = BoardGeometry.layout(720f, 720f, 15, 15)
        val cell = layout.cell
        val x0 = BoardGeometry.screenX(0f, layout)
        val y0 = BoardGeometry.screenY(0f, layout)
        // 0.45 格仍属于最近的交叉点
        assertEquals(0 to 0, BoardGeometry.hitTest(x0 + cell * 0.45f, y0 - cell * 0.45f, layout))
        // 0.47 格超过命中阈值，必须拒绝，避免边界误触
        assertNull(BoardGeometry.hitTest(x0 + cell * 0.47f, y0, layout))
        assertNull(BoardGeometry.hitTest(x0, y0 + cell * 0.47f, layout))
        // 棋盘外一格之外绝不能被映射到边缘棋子
        assertNull(BoardGeometry.hitTest(BoardGeometry.screenX(-1f, layout), BoardGeometry.screenY(0f, layout), layout))
        assertNull(BoardGeometry.hitTest(BoardGeometry.screenX(15f, layout), BoardGeometry.screenY(0f, layout), layout))
        // 四个角全部命中
        assertEquals(0 to 0, BoardGeometry.hitTest(x0, y0, layout))
        assertEquals(14 to 0, BoardGeometry.hitTest(BoardGeometry.screenX(14f, layout), y0, layout))
        assertEquals(0 to 14, BoardGeometry.hitTest(x0, BoardGeometry.screenY(14f, layout), layout))
        assertEquals(14 to 14, BoardGeometry.hitTest(BoardGeometry.screenX(14f, layout), BoardGeometry.screenY(14f, layout), layout))
    }

    @Test
    fun zoomClampsBetweenOneAndSixAndKeepsHitMappingExact() {
        val base = BoardGeometry.layout(900f, 1200f, 12, 18)
        val centerX = 900f / 2f
        val centerY = 1200f / 2f
        val zoomedOut = BoardGeometry.zoomAroundPoint(900f, 1200f, 12, 18, 3f, 0f, 0f, centerX, centerY, 0.01f)
        assertEquals(1f, zoomedOut.zoom, 0.0001f)
        assertEquals(0f, zoomedOut.panX, 0.0001f)
        assertEquals(0f, zoomedOut.panY, 0.0001f)

        val zoomedMax = BoardGeometry.zoomAroundPoint(900f, 1200f, 12, 18, 4f, 0f, 0f, centerX, centerY, 99f)
        assertEquals(BoardGeometry.MAX_ZOOM, zoomedMax.zoom, 0.0001f)
        val layout = BoardGeometry.layout(900f, 1200f, 12, 18, zoomedMax.zoom, zoomedMax.panX, zoomedMax.panY)
        for (x in 0 until 12) {
            for (y in 0 until 18) {
                val sx = BoardGeometry.screenX(x.toFloat(), layout)
                val sy = BoardGeometry.screenY(y.toFloat(), layout)
                if (sx in 0f..900f && sy in 0f..1200f) {
                    assertEquals("zoomed hit ($x,$y)", x to y, BoardGeometry.hitTest(sx, sy, layout))
                }
            }
        }
        assertTrue(base.cell < layout.cell)
    }

    @Test
    fun pinchZoomKeepsBoardCoordinateUnderFocusStable() {
        val w = 900f
        val h = 1200f
        val cols = 12
        val rows = 18
        val before = BoardGeometry.layout(w, h, cols, rows)
        val fx = BoardGeometry.screenX(5f, before)
        val fy = BoardGeometry.screenY(8f, before)
        val afterVp = BoardGeometry.zoomAroundPoint(w, h, cols, rows, 1f, 0f, 0f, fx, fy, 2.0f)
        assertEquals(2f, afterVp.zoom, 0.0001f)
        val after = BoardGeometry.layout(w, h, cols, rows, afterVp.zoom, afterVp.panX, afterVp.panY)
        assertEquals(fx, BoardGeometry.screenX(5f, after), 0.05f)
        assertEquals(fy, BoardGeometry.screenY(8f, after), 0.05f)
        assertEquals(5 to 8, BoardGeometry.hitTest(fx, fy, after))
    }

    @Test
    fun panClampPreventsBoardFromLeavingViewportAndRoundTripsAfterPan() {
        val w = 900f
        val h = 1200f
        val cols = 12
        val rows = 18
        val zoom = 2.5f
        val (panX, panY) = BoardGeometry.clampPan(w, h, cols, rows, zoom, 99_999f, -99_999f)
        val layout = BoardGeometry.layout(w, h, cols, rows, zoom, panX, panY)
        val cell = layout.cell
        val maxPanX = (BoardGeometry.widthUnits(cols) * cell - w) / 2f
        val maxPanY = (BoardGeometry.heightUnits(rows) * cell - h) / 2f
        assertEquals(maxPanX, panX, 0.01f)
        assertEquals(-maxPanY, panY, 0.01f)
        for (x in 0 until cols) {
            for (y in 0 until rows) {
                val sx = BoardGeometry.screenX(x.toFloat(), layout)
                val sy = BoardGeometry.screenY(y.toFloat(), layout)
                if (sx in 0f..w && sy in 0f..h) {
                    assertEquals("panned hit ($x,$y)", x to y, BoardGeometry.hitTest(sx, sy, layout))
                }
            }
        }
        // 未放大时禁止拖动
        val (zeroX, zeroY) = BoardGeometry.clampPan(w, h, cols, rows, 1f, 120f, -80f)
        assertEquals(0f, zeroX, 0.0001f)
        assertEquals(0f, zeroY, 0.0001f)
    }

    @Test
    fun focusPanCentersInBoardInteriorAndClampsAtEdges() {
        val w = 720f
        val h = 1080f
        val vp = BoardGeometry.focusPan(w, h, 12, 18, 5, 8, 2.2f)
        assertEquals(2.2f, vp.zoom, 0.0001f)
        val layout = BoardGeometry.layout(w, h, 12, 18, vp.zoom, vp.panX, vp.panY)
        assertEquals(w / 2f, BoardGeometry.screenX(5f, layout), 0.05f)
        assertEquals(h / 2f, BoardGeometry.screenY(8f, layout), 0.05f)

        val edge = BoardGeometry.focusPan(w, h, 12, 18, 11, 17, 2.2f)
        val edgeLayout = BoardGeometry.layout(w, h, 12, 18, edge.zoom, edge.panX, edge.panY)
        val sx = BoardGeometry.screenX(11f, edgeLayout)
        val sy = BoardGeometry.screenY(17f, edgeLayout)
        assertTrue(sx in 0f..w && sy in 0f..h)
        assertEquals(11 to 17, BoardGeometry.hitTest(sx, sy, edgeLayout))
    }

    @Test
    fun denseFortyByFortyBoardRemainsAccurateAfterZoom() {
        val vp = BoardGeometry.focusPan(900f, 900f, 40, 40, 39, 39, 4f)
        val layout = BoardGeometry.layout(900f, 900f, 40, 40, vp.zoom, vp.panX, vp.panY)
        assertTrue(layout.cell > 40f)
        val sx = BoardGeometry.screenX(39f, layout)
        val sy = BoardGeometry.screenY(39f, layout)
        assertEquals(39 to 39, BoardGeometry.hitTest(sx, sy, layout))
        val neighborX = BoardGeometry.screenX(38f, layout)
        val neighborY = BoardGeometry.screenY(38f, layout)
        assertEquals(38 to 39, BoardGeometry.hitTest(neighborX, sy, layout))
        assertEquals(39 to 38, BoardGeometry.hitTest(sx, neighborY, layout))
    }
}