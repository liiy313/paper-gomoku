package com.papergomoku.v3.match

import com.papergomoku.model.Coord
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 棋盘视口状态；与棋局状态分离保存，切换 Tab 后可以恢复缩放与拖动。 */
data class BoardViewport(
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val cols: Int = 0,
    val rows: Int = 0,
)

/** 一次布局后的不可变投影参数（单位：px）。 */
data class BoardLayout(
    val viewportW: Float,
    val viewportH: Float,
    val cols: Int,
    val rows: Int,
    val baseCell: Float,
    val zoom: Float,
    val panX: Float,
    val panY: Float,
) {
    val widthUnits: Float get() = BoardGeometry.widthUnits(cols)
    val heightUnits: Float get() = BoardGeometry.heightUnits(rows)
    val centerX: Float get() = widthUnits / 2f
    val centerY: Float get() = heightUnits / 2f
    val cell: Float get() = baseCell * zoom
}

/**
 * 棋盘唯一坐标投影与命中判定逻辑。
 *
 * 被 Canvas 绘制、触摸命中和 JVM 单元测试共同使用，保证：
 *  - 交点数量严格为 cols × rows，横纵格距始终为正方形；
 *  - 任意 5–40 矩形棋盘、任意缩放/拖动后，绘制与 hitTest 完全一致；
 *  - 屏幕坐标与棋盘坐标的往返误差在半个格子以内。
 *
 * 坐标约定与 V2 GameState 一致：x 从左到右 0 起，y 从下到上 0 起。
 */
object BoardGeometry {
    const val MARGIN_CELLS = 1.25f
    const val MAX_ZOOM = 6f
    const val FIT_SCALE = 0.96f
    const val HIT_RADIUS_CELLS = 0.46f

    fun widthUnits(cols: Int): Float = (cols - 1) + 2f * MARGIN_CELLS
    fun heightUnits(rows: Int): Float = (rows - 1) + 2f * MARGIN_CELLS

    fun baseCell(viewW: Float, viewH: Float, cols: Int, rows: Int): Float {
        if (viewW <= 0f || viewH <= 0f || cols <= 0 || rows <= 0) return 0f
        return min(viewW / widthUnits(cols), viewH / heightUnits(rows)) * FIT_SCALE
    }

    fun layout(
        viewW: Float,
        viewH: Float,
        cols: Int,
        rows: Int,
        zoom: Float = 1f,
        panX: Float = 0f,
        panY: Float = 0f,
    ): BoardLayout {
        val z = zoom.coerceIn(1f, MAX_ZOOM)
        return BoardLayout(
            viewportW = viewW,
            viewportH = viewH,
            cols = cols,
            rows = rows,
            baseCell = baseCell(viewW, viewH, cols, rows),
            zoom = z,
            panX = panX,
            panY = panY,
        )
    }

    fun screenX(ix: Float, layout: BoardLayout): Float =
        layout.viewportW / 2f + layout.panX + (MARGIN_CELLS + ix - layout.centerX) * layout.cell

    fun screenY(iy: Float, layout: BoardLayout): Float =
        layout.viewportH / 2f + layout.panY - (MARGIN_CELLS + iy - layout.centerY) * layout.cell

    /** 限制拖动范围，避免棋盘被完全拖出视口；未放大时恒为 0。 */
    fun clampPan(
        viewW: Float,
        viewH: Float,
        cols: Int,
        rows: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): Pair<Float, Float> {
        if (zoom <= 1.001f) return 0f to 0f
        val cell = baseCell(viewW, viewH, cols, rows) * zoom
        val scaledW = widthUnits(cols) * cell
        val scaledH = heightUnits(rows) * cell
        val maxPanX = max(0f, (scaledW - viewW) / 2f)
        val maxPanY = max(0f, (scaledH - viewH) / 2f)
        return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
    }

    /**
     * 命中最近交点。超出实际棋盘范围或距离交点大于 0.46 格（含边缘余量）返回 null。
     */
    fun hitTest(px: Float, py: Float, layout: BoardLayout): Pair<Int, Int>? {
        val cell = layout.cell
        if (cell <= 0f) return null
        val gx = layout.centerX + (px - layout.viewportW / 2f - layout.panX) / cell
        val gy = layout.centerY - (py - layout.viewportH / 2f - layout.panY) / cell
        val ix = (gx - MARGIN_CELLS).roundToInt()
        val iy = (gy - MARGIN_CELLS).roundToInt()
        if (ix !in 0 until layout.cols || iy !in 0 until layout.rows) return null
        val dx = kotlin.math.abs(screenX(ix.toFloat(), layout) - px)
        val dy = kotlin.math.abs(screenY(iy.toFloat(), layout) - py)
        if (dx > cell * HIT_RADIUS_CELLS || dy > cell * HIT_RADIUS_CELLS) return null
        return ix to iy
    }

    /** 聚焦某个交点：缩放到至少 [minZoom]，并把该点移到视口中心附近（再按边界夹紧）。 */
    fun focusPan(
        viewW: Float,
        viewH: Float,
        cols: Int,
        rows: Int,
        x: Int,
        y: Int,
        zoom: Float,
    ): BoardViewport {
        if (x !in 0 until cols || y !in 0 until rows || viewW <= 0f || viewH <= 0f) {
            return BoardViewport(zoom, 0f, 0f, cols, rows)
        }
        val z = zoom.coerceIn(1f, MAX_ZOOM)
        val cell = baseCell(viewW, viewH, cols, rows) * z
        val centerX = widthUnits(cols) / 2f
        val centerY = heightUnits(rows) / 2f
        val rawPanX = -(MARGIN_CELLS + x - centerX) * cell
        val rawPanY = (MARGIN_CELLS + y - centerY) * cell
        val (clampedX, clampedY) = clampPan(viewW, viewH, cols, rows, z, rawPanX, rawPanY)
        return BoardViewport(z, clampedX, clampedY, cols, rows)
    }

    /** 以某个屏幕焦点为中心缩放（双指缩放），保持焦点下的棋盘坐标不动。 */
    fun zoomAroundPoint(
        viewW: Float,
        viewH: Float,
        cols: Int,
        rows: Int,
        initialZoom: Float,
        initialPanX: Float,
        initialPanY: Float,
        initialFocusX: Float,
        initialFocusY: Float,
        scaleFactor: Float,
    ): BoardViewport {
        val base = baseCell(viewW, viewH, cols, rows)
        if (base <= 0f) return BoardViewport(1f, 0f, 0f, cols, rows)
        val startCell = base * initialZoom
        val newZoom = (initialZoom * scaleFactor).coerceIn(1f, MAX_ZOOM)
        val u = (initialFocusX - viewW / 2f - initialPanX) / startCell
        val w = (viewH / 2f + initialPanY - initialFocusY) / startCell
        if (newZoom <= 1.001f) return BoardViewport(1f, 0f, 0f, cols, rows)
        val newCell = base * newZoom
        val rawPanX = initialFocusX - viewW / 2f - u * newCell
        val rawPanY = initialFocusY - viewH / 2f + w * newCell
        val (clampedX, clampedY) = clampPan(viewW, viewH, cols, rows, newZoom, rawPanX, rawPanY)
        return BoardViewport(newZoom, clampedX, clampedY, cols, rows)
    }

    /** 测试/读屏辅助：交点的无障碍名称。 */
    fun pointName(x: Int, y: Int, stone: Int): String {
        val base = "${Coord.name(x, y)}（第 ${x + 1} 列，第 ${y + 1} 行）"
        return when (stone) {
            1 -> "$base 黑棋"
            2 -> "$base 白棋"
            else -> "$base 空点"
        }
    }
}