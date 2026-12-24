package com.papergomoku.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 作文本风格的棋盘：
 *  - 交点数量严格等于 cols × rows，横纵格子始终是正方形，不会被屏幕拉变形；
 *  - 默认自适应屏幕，支持双指缩放、单指拖动、按钮缩放；
 *  - 点击交叉点录入棋子，长按已有棋子可移除纠错；
 *  - 推荐落点用醒目的橙色脉冲光圈、行列引导线和「推荐」标签标出。
 */
class BoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onIntersectionTap: ((x: Int, y: Int) -> Unit)? = null
    var onStoneLongPress: ((x: Int, y: Int) -> Unit)? = null

    private var state: GameState? = null
    private var geometryCols = -1
    private var geometryRows = -1
    private var recommendation: Recommendation? = null
    private var winLine: List<Move>? = null
    private var candidates: List<CandidateInfo> = emptyList()
    private var mustBlock: List<Pair<Int, Int>> = emptyList()
    private var dangerPoints: List<Pair<Int, Int>> = emptyList()
    private var focusPoint: Pair<Int, Int>? = null

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val marginCells = 1.25f
    private val maxZoom = 6f

    private var viewportW = 1f
    private var viewportH = 1f
    private var baseCell = 1f
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var boardCenterX = 0f
    private var boardCenterY = 0f
    private var boardWidthUnits = 1f
    private var boardHeightUnits = 1f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val boldTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val touchSlop = 8f * density
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var pinching = false
    private var longPressHandled = false
    private var activePointerId = -1

    private var initialDistance = 1f
    private var initialZoom = 1f
    private var initialFocusX = 0f
    private var initialFocusY = 0f
    private var initialPanX = 0f
    private var initialPanY = 0f

    private val longPressRunnable = Runnable {
        if (!dragging && !pinching && activePointerId != -1 && !longPressHandled) {
            val hit = hitTest(downX, downY)
            val st = state
            if (hit != null && st != null && st.stoneAt(hit.first, hit.second) != GameState.EMPTY) {
                longPressHandled = true
                dragging = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onStoneLongPress?.invoke(hit.first, hit.second)
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun bindState(newState: GameState) {
        // GameState 是原地修改尺寸的同一对象，必须单独记录上次几何尺寸，
        // 否则 15×15 -> 12×18 后仍沿用旧格距与旧中心，交叉点会错位。
        val sizeChanged = state == null || geometryCols != newState.cols || geometryRows != newState.rows
        state = newState
        geometryCols = newState.cols
        geometryRows = newState.rows
        if (sizeChanged) {
            updateBaseGeometry()
            resetViewport()
        }
        invalidate()
    }

    fun setRecommendation(rec: Recommendation?) {
        recommendation = rec
        invalidate()
    }

    fun setWinLine(line: List<Move>?) {
        winLine = line
        invalidate()
    }

    fun setCandidates(list: List<CandidateInfo>) {
        candidates = list
        invalidate()
    }

    fun setThreatMarks(block: List<Pair<Int, Int>>, danger: List<Pair<Int, Int>>) {
        mustBlock = block
        dangerPoints = danger
        invalidate()
    }

    fun clearProOverlays() {
        candidates = emptyList()
        mustBlock = emptyList()
        dangerPoints = emptyList()
        focusPoint = null
        invalidate()
    }

    /** 候选/复盘定位：缩放到至少 [minZoom] 并把交叉点平移到视口中心。 */
    fun focusOn(x: Int, y: Int, minZoom: Float = 2.0f) {
        val st = state ?: return
        if (!st.inBoard(x, y)) return
        if (viewportW <= 1f || viewportH <= 1f) {
            post { focusOn(x, y, minZoom) }
            return
        }
        zoom = zoom.coerceAtLeast(minZoom.coerceIn(1f, maxZoom))
        val cell = cellPx()
        panX = -(marginCells + x - boardCenterX) * cell
        panY = (marginCells + y - boardCenterY) * cell
        focusPoint = x to y
        clampPan()
        invalidate()
    }

    fun refresh() {
        invalidate()
    }

    fun resetViewport() {
        zoom = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    fun zoomIn() {
        changeZoomAroundCenter(1.3f)
    }

    fun zoomOut() {
        changeZoomAroundCenter(1f / 1.3f)
    }

    fun canZoomIn(): Boolean = zoom < maxZoom - 0.01f
    fun canZoomOut(): Boolean = zoom > 1.01f
    fun isZoomed(): Boolean = zoom > 1.01f

    private fun changeZoomAroundCenter(factor: Float) {
        val newZoom = (zoom * factor).coerceIn(1f, maxZoom)
        if (abs(newZoom - zoom) < 0.001f) return
        zoom = newZoom
        if (zoom <= 1.001f) {
            panX = 0f
            panY = 0f
        }
        clampPan()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewportW = max(1, w).toFloat()
        viewportH = max(1, h).toFloat()
        updateBaseGeometry()
        panX = 0f
        panY = 0f
    }

    private fun updateBaseGeometry() {
        val st = state ?: return
        if (viewportW <= 1f || viewportH <= 1f) return
        boardWidthUnits = (st.cols - 1) + 2f * marginCells
        boardHeightUnits = (st.rows - 1) + 2f * marginCells
        boardCenterX = boardWidthUnits / 2f
        boardCenterY = boardHeightUnits / 2f
        baseCell = min(viewportW / boardWidthUnits, viewportH / boardHeightUnits) * 0.96f
    }

    private fun cellPx(): Float = baseCell * zoom

    private fun screenX(ix: Float): Float =
        viewportW / 2f + panX + (marginCells + ix - boardCenterX) * cellPx()

    private fun screenY(iy: Float): Float =
        viewportH / 2f + panY - (marginCells + iy - boardCenterY) * cellPx()

    private fun clampPan() {
        val cell = cellPx()
        val scaledW = boardWidthUnits * cell
        val scaledH = boardHeightUnits * cell
        val maxPanX = max(0f, (scaledW - viewportW) / 2f)
        val maxPanY = max(0f, (scaledH - viewportH) / 2f)
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val st = state ?: return
        if (viewportW <= 1f || viewportH <= 1f) return
        val cell = cellPx()

        drawBoardBackground(canvas, st, cell)
        drawGrid(canvas, st, cell)
        drawStarPoints(canvas, st, cell)
        drawCoordinates(canvas, st, cell)
        drawRecommendationGuides(canvas, st, cell)
        drawStones(canvas, st, cell)
        drawThreatMarks(canvas, st, cell)
        drawWinHighlight(canvas, cell)
        drawCandidates(canvas, st, cell)
        drawRecommendationMarker(canvas, st, cell)
        drawFocusMarker(canvas, st, cell)

        if (recommendation != null) postInvalidateOnAnimation()
    }

    private fun drawBoardBackground(canvas: Canvas, st: GameState, cell: Float) {
        val left = screenX(-marginCells)
        val top = screenY(st.rows - 1 + marginCells)
        val right = screenX(st.cols - 1 + marginCells)
        val bottom = screenY(-marginCells)
        val radius = cell * 0.28f
        val rect = RectF(left, top, right, bottom)

        fillPaint.shader = null
        fillPaint.color = Color.parseColor("#66000000")
        canvas.drawRoundRect(RectF(left + cell * 0.05f, top + cell * 0.10f, right + cell * 0.05f, bottom + cell * 0.10f), radius, radius, fillPaint)

        fillPaint.color = Color.parseColor("#0C1628")
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        strokePaint.shader = null
        strokePaint.color = Color.parseColor("#2A4A72")
        strokePaint.strokeWidth = max(1.2f * density, 1.1f * density)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        // 深色科技网格的淡扫描线纹理
        strokePaint.color = Color.parseColor("#143A6A9F")
        strokePaint.strokeWidth = max(1f, 0.5f * density)
        val step = cell * 0.5f
        var y = top + cell * 0.35f
        while (y < bottom - cell * 0.2f) {
            canvas.drawLine(left + cell * 0.25f, y, right - cell * 0.25f, y, strokePaint)
            y += step * 2f
        }
    }

    private fun drawGrid(canvas: Canvas, st: GameState, cell: Float) {
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = Color.parseColor("#31557F")
        strokePaint.strokeWidth = (cell * 0.05f).coerceIn(0.9f * density, 2.2f * density)

        for (x in 0 until st.cols) {
            canvas.drawLine(screenX(x.toFloat()), screenY(0f), screenX(x.toFloat()), screenY((st.rows - 1).toFloat()), strokePaint)
        }
        for (y in 0 until st.rows) {
            canvas.drawLine(screenX(0f), screenY(y.toFloat()), screenX((st.cols - 1).toFloat()), screenY(y.toFloat()), strokePaint)
        }

        // 每 5 路线与外边框略深，接近作文本的淡棕色格线
        strokePaint.color = Color.parseColor("#4A7FB3")
        strokePaint.strokeWidth = (cell * 0.075f).coerceIn(1.2f * density, 2.8f * density)
        for (x in 0 until st.cols) {
            if (x == 0 || x == st.cols - 1 || x % 5 == 0) {
                canvas.drawLine(screenX(x.toFloat()), screenY(0f), screenX(x.toFloat()), screenY((st.rows - 1).toFloat()), strokePaint)
            }
        }
        for (y in 0 until st.rows) {
            if (y == 0 || y == st.rows - 1 || y % 5 == 0) {
                canvas.drawLine(screenX(0f), screenY(y.toFloat()), screenX((st.cols - 1).toFloat()), screenY(y.toFloat()), strokePaint)
            }
        }
    }

    private fun drawStarPoints(canvas: Canvas, st: GameState, cell: Float) {
        val xs = starPositions(st.cols)
        val ys = starPositions(st.rows)
        if (xs.isEmpty() || ys.isEmpty()) return
        fillPaint.shader = null
        fillPaint.color = Color.parseColor("#62D6FF")
        val radius = (cell * 0.11f).coerceIn(1.6f * density, 4.5f * density)
        for (x in xs) {
            for (y in ys) {
                canvas.drawCircle(screenX(x.toFloat()), screenY(y.toFloat()), radius, fillPaint)
            }
        }
    }

    private fun starPositions(n: Int): List<Int> {
        if (n < 9) return emptyList()
        if (n < 13) return listOf((n - 1) / 2)
        val edge = if (n >= 15) 3 else 2
        val mid = (n - 1) / 2
        return if (n % 2 == 0) {
            listOf(edge, n - 1 - edge).distinct()
        } else {
            listOf(edge, mid, n - 1 - edge).distinct().sorted()
        }
    }

    private fun drawCoordinates(canvas: Canvas, st: GameState, cell: Float) {
        val step = when {
            cell >= 11.5f * density -> 1
            cell >= 7.5f * density -> 2
            else -> 5
        }
        val textSize = (cell * 0.42f).coerceIn(6.8f * density, 12.5f * scaledDensity)
        textPaint.textSize = textSize
        textPaint.color = Color.parseColor("#9FC3E8")
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        val topLineY = screenY((st.rows - 1).toFloat())
        val colBaseline = topLineY - cell * 0.24f - (textPaint.descent() + textPaint.ascent()) / 2f
        var lastDrawnCol = -100
        for (x in 0 until st.cols) {
            val isLast = x == st.cols - 1
            val shouldDraw = x % step == 0 || (isLast && x - lastDrawnCol >= step)
            if (shouldDraw) {
                val label = Coord.columnLabel(x)
                val sx = screenX(x.toFloat()).coerceIn(textSize * 0.6f, viewportW - textSize * 0.6f)
                canvas.drawText(label, sx, colBaseline, textPaint)
                lastDrawnCol = x
            }
        }

        val leftLineX = screenX(0f)
        val rowBaselineOffset = -(textPaint.ascent() + textPaint.descent()) / 2f
        val rowLabelX = leftLineX - cell * 0.46f
        var lastDrawnRow = -100
        for (y in 0 until st.rows) {
            val isLast = y == st.rows - 1
            val shouldDraw = y % step == 0 || (isLast && y - lastDrawnRow >= step)
            if (shouldDraw) {
                canvas.drawText((y + 1).toString(), rowLabelX, screenY(y.toFloat()) + rowBaselineOffset, textPaint)
                lastDrawnRow = y
            }
        }
    }

    private fun isRecommendationMarkable(st: GameState, rec: Recommendation): Boolean {
        if (!st.inBoard(rec.x, rec.y)) return false
        val stone = st.stoneAt(rec.x, rec.y)
        return stone == GameState.EMPTY || stone == rec.color
    }

    private fun drawRecommendationGuides(canvas: Canvas, st: GameState, cell: Float) {
        val rec = recommendation ?: return
        if (!isRecommendationMarkable(st, rec)) return
        strokePaint.shader = null
        strokePaint.color = Color.parseColor("#B3FFB020")
        strokePaint.strokeWidth = max(1.1f * density, cell * 0.06f)
        strokePaint.pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
        val cx = screenX(rec.x.toFloat())
        val cy = screenY(rec.y.toFloat())
        canvas.drawLine(screenX(0f), cy, screenX((st.cols - 1).toFloat()), cy, strokePaint)
        canvas.drawLine(cx, screenY(0f), cx, screenY((st.rows - 1).toFloat()), strokePaint)
        strokePaint.pathEffect = null
    }

    private fun drawStones(canvas: Canvas, st: GameState, cell: Float) {
        val radius = cell * 0.415f
        val shadowOffset = radius * 0.08f
        val stoneStroke = max(1f * density, radius * 0.075f)

        for (move in st.history) {
            if (!st.inBoard(move.x, move.y)) continue
            val cx = screenX(move.x.toFloat())
            val cy = screenY(move.y.toFloat())
            // 阴影
            fillPaint.shader = null
            fillPaint.color = Color.parseColor("#30000000")
            canvas.drawCircle(cx + shadowOffset, cy + shadowOffset, radius * 1.01f, fillPaint)

            if (move.color == GameState.BLACK) {
                fillPaint.color = Color.parseColor("#04070D")
                canvas.drawCircle(cx, cy, radius, fillPaint)
                fillPaint.color = Color.parseColor("#26364D")
                canvas.drawCircle(cx - radius * 0.20f, cy - radius * 0.24f, radius * 0.58f, fillPaint)
                fillPaint.color = Color.parseColor("#0A101C")
                canvas.drawCircle(cx, cy, radius * 0.74f, fillPaint)
                fillPaint.color = Color.parseColor("#665CD7FF")
                canvas.drawCircle(cx - radius * 0.30f, cy - radius * 0.34f, radius * 0.16f, fillPaint)
            } else {
                fillPaint.color = Color.parseColor("#D9E8FF")
                canvas.drawCircle(cx, cy, radius, fillPaint)
                fillPaint.color = Color.parseColor("#AFC7E8")
                canvas.drawCircle(cx + radius * 0.12f, cy + radius * 0.16f, radius * 0.72f, fillPaint)
                fillPaint.color = Color.parseColor("#F4F9FF")
                canvas.drawCircle(cx - radius * 0.10f, cy - radius * 0.12f, radius * 0.62f, fillPaint)
                strokePaint.shader = null
                strokePaint.color = Color.parseColor("#6F8FB8")
                strokePaint.strokeWidth = stoneStroke
                strokePaint.pathEffect = null
                canvas.drawCircle(cx, cy, radius - stoneStroke * 0.3f, strokePaint)
            }
        }

        // 最后一手红点标记
        val last = st.history.lastOrNull() ?: return
        if (!st.inBoard(last.x, last.y)) return
        val lx = screenX(last.x.toFloat())
        val ly = screenY(last.y.toFloat())
        fillPaint.shader = null
        fillPaint.color = Color.parseColor("#0B1220")
        canvas.drawCircle(lx, ly, max(1.6f * density, radius * 0.21f), fillPaint)
        fillPaint.color = Color.parseColor("#FF5A5F")
        canvas.drawCircle(lx, ly, max(1.1f * density, radius * 0.14f), fillPaint)
    }

    private fun drawWinHighlight(canvas: Canvas, cell: Float) {
        val line = winLine ?: return
        if (line.size < 2) return
        val first = line.first()
        val last = line.last()
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = Color.parseColor("#55FFD166")
        strokePaint.strokeWidth = cell * 0.34f
        canvas.drawLine(screenX(first.x.toFloat()), screenY(first.y.toFloat()), screenX(last.x.toFloat()), screenY(last.y.toFloat()), strokePaint)

        strokePaint.color = Color.parseColor("#FFD166")
        strokePaint.strokeWidth = max(2f * density, cell * 0.085f)
        val radius = cell * 0.47f
        for (m in line) {
            canvas.drawCircle(screenX(m.x.toFloat()), screenY(m.y.toFloat()), radius, strokePaint)
        }
    }

    private fun drawRecommendationMarker(canvas: Canvas, st: GameState, cell: Float) {
        val rec = recommendation ?: return
        if (!isRecommendationMarkable(st, rec)) return
        val cx = screenX(rec.x.toFloat())
        val cy = screenY(rec.y.toFloat())
        val radius = cell * 0.415f
        // 自动对弈模式下推荐棋子已直接落到棋盘上：只在外侧画脉冲光圈和标签，不遮挡棋子本身。
        val placed = st.stoneAt(rec.x, rec.y) == rec.color

        val phase = (System.currentTimeMillis() % 1400L) / 1400f
        val pulse = (sin(phase * 2.0 * Math.PI).toFloat() + 1f) / 2f

        if (placed) {
            strokePaint.shader = null
            strokePaint.pathEffect = null
            strokePaint.color = Color.argb((185 + (pulse * 70).toInt()), 255, 100, 0)
            strokePaint.strokeWidth = (cell * 0.12f).coerceIn(2.2f * density, 4.5f * density)
            canvas.drawCircle(cx, cy, radius * (1.16f + 0.07f * pulse), strokePaint)
        } else {
            fillPaint.shader = null
            fillPaint.color = Color.argb((38 + (pulse * 42).toInt()), 255, 109, 0)
            canvas.drawCircle(cx, cy, radius * (1.12f + 0.10f * pulse), fillPaint)

            strokePaint.shader = null
            strokePaint.pathEffect = null
            strokePaint.color = Color.argb((170 + (pulse * 85).toInt()), 255, 100, 0)
            strokePaint.strokeWidth = (cell * 0.13f).coerceIn(2.2f * density, 4.5f * density)
            canvas.drawCircle(cx, cy, radius * (1.00f + 0.07f * pulse), strokePaint)

            fillPaint.color = Color.parseColor("#FF6D00")
            canvas.drawCircle(cx, cy, max(2.4f * density, radius * 0.26f), fillPaint)
            fillPaint.color = Color.WHITE
            canvas.drawCircle(cx, cy, max(1.0f * density, radius * 0.10f), fillPaint)
        }

        // 「推荐」小标签
        val label = "推荐"
        boldTextPaint.textSize = (cell * 0.36f).coerceIn(9f * scaledDensity, 12f * scaledDensity)
        boldTextPaint.color = Color.WHITE
        val textW = boldTextPaint.measureText(label)
        val padH = 5f * density
        val padV = 3f * density
        val badgeW = textW + padH * 2f
        val badgeH = boldTextPaint.descent() - boldTextPaint.ascent() + padV * 2f
        var bx = cx + radius * 0.62f
        var by = cy - radius * 1.72f - badgeH
        bx = bx.coerceIn(2f * density, max(2f * density, viewportW - badgeW - 2f * density))
        by = by.coerceIn(2f * density, max(2f * density, viewportH - badgeH - 2f * density))
        val badgeRect = RectF(bx, by, bx + badgeW, by + badgeH)
        fillPaint.color = Color.parseColor("#FF6D00")
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, fillPaint)
        canvas.drawText(label, bx + badgeW / 2f, by + padV - boldTextPaint.ascent(), boldTextPaint)
    }

    private fun drawThreatMarks(canvas: Canvas, st: GameState, cell: Float) {
        val radius = cell * 0.42f
        for ((x, y) in mustBlock) {
            if (!st.inBoard(x, y) || st.stoneAt(x, y) != GameState.EMPTY) continue
            val cx = screenX(x.toFloat()); val cy = screenY(y.toFloat())
            strokePaint.shader = null; strokePaint.pathEffect = null
            strokePaint.color = Color.parseColor("#FF4D6D")
            strokePaint.strokeWidth = (cell * 0.10f).coerceIn(1.8f * density, 4.2f * density)
            canvas.drawCircle(cx, cy, radius, strokePaint)
            canvas.drawLine(cx - radius * 0.55f, cy - radius * 0.55f, cx + radius * 0.55f, cy + radius * 0.55f, strokePaint)
            canvas.drawLine(cx - radius * 0.55f, cy + radius * 0.55f, cx + radius * 0.55f, cy - radius * 0.55f, strokePaint)
        }
        for ((x, y) in dangerPoints) {
            if (!st.inBoard(x, y) || st.stoneAt(x, y) != GameState.EMPTY) continue
            if (mustBlock.any { it.first == x && it.second == y }) continue
            val cx = screenX(x.toFloat()); val cy = screenY(y.toFloat())
            strokePaint.shader = null
            strokePaint.color = Color.parseColor("#CCFFD166")
            strokePaint.strokeWidth = (cell * 0.07f).coerceIn(1.4f * density, 3.2f * density)
            strokePaint.pathEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
            canvas.drawCircle(cx, cy, radius * 0.9f, strokePaint)
            strokePaint.pathEffect = null
        }
    }

    private fun drawCandidates(canvas: Canvas, st: GameState, cell: Float) {
        if (candidates.isEmpty()) return
        val radius = cell * 0.33f
        for (c in candidates.sortedBy { it.rank }) {
            if (!st.inBoard(c.x, c.y) || st.stoneAt(c.x, c.y) != GameState.EMPTY) continue
            val cx = screenX(c.x.toFloat()); val cy = screenY(c.y.toFloat())
            val col = when (c.rank) {
                1 -> Color.parseColor("#FFB020")
                2 -> Color.parseColor("#35D0FF")
                else -> Color.parseColor("#B388FF")
            }
            fillPaint.shader = null; fillPaint.color = col; fillPaint.alpha = 235
            canvas.drawCircle(cx, cy, radius, fillPaint)
            fillPaint.alpha = 255
            boldTextPaint.textSize = (cell * 0.42f).coerceIn(8f * scaledDensity, 15f * scaledDensity)
            boldTextPaint.color = Color.parseColor("#06101E")
            val label = c.rank.toString()
            val baseline = cy - (boldTextPaint.descent() + boldTextPaint.ascent()) / 2f
            canvas.drawText(label, cx, baseline, boldTextPaint)
        }
    }

    private fun drawFocusMarker(canvas: Canvas, st: GameState, cell: Float) {
        val p = focusPoint ?: return
        if (!st.inBoard(p.first, p.second)) return
        val cx = screenX(p.first.toFloat()); val cy = screenY(p.second.toFloat())
        val phase = (System.currentTimeMillis() % 1600L) / 1600f
        val pulse = (sin(phase * 2.0 * Math.PI).toFloat() + 1f) / 2f
        strokePaint.shader = null; strokePaint.pathEffect = null
        strokePaint.color = Color.argb((150 + 90 * pulse).toInt(), 53, 208, 255)
        strokePaint.strokeWidth = (cell * 0.11f).coerceIn(2f * density, 4.5f * density)
        canvas.drawCircle(cx, cy, cell * (0.58f + 0.08f * pulse), strokePaint)
        postInvalidateOnAnimation()
    }

    private fun hitTest(px: Float, py: Float): Pair<Int, Int>? {
        val st = state ?: return null
        val cell = cellPx()
        if (cell <= 0f) return null
        val gx = boardCenterX + (px - viewportW / 2f - panX) / cell
        val gy = boardCenterY - (py - viewportH / 2f - panY) / cell
        val ix = (gx - marginCells).roundToInt()
        val iy = (gy - marginCells).roundToInt()
        if (!st.inBoard(ix, iy)) return null
        val dx = abs(screenX(ix.toFloat()) - px)
        val dy = abs(screenY(iy.toFloat()) - py)
        if (dx > cell * 0.46f || dy > cell * 0.46f) return null
        return ix to iy
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                downTime = System.currentTimeMillis()
                dragging = false
                pinching = false
                longPressHandled = false
                initialPanX = panX
                initialPanY = panY
                initialFocusX = event.x
                initialFocusY = event.y
                postDelayed(longPressRunnable, 560L)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    removeCallbacks(longPressRunnable)
                    pinching = true
                    dragging = true
                    initialDistance = max(1f, distanceBetween(event, 0, 1))
                    initialZoom = zoom
                    initialPanX = panX
                    initialPanY = panY
                    initialFocusX = (event.getX(0) + event.getX(1)) / 2f
                    initialFocusY = (event.getY(0) + event.getY(1)) / 2f
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    if (!pinching) {
                        pinching = true
                        dragging = true
                        initialDistance = max(1f, distanceBetween(event, 0, 1))
                        initialZoom = zoom
                        initialPanX = panX
                        initialPanY = panY
                        initialFocusX = (event.getX(0) + event.getX(1)) / 2f
                        initialFocusY = (event.getY(0) + event.getY(1)) / 2f
                    }
                    val currentDistance = max(1f, distanceBetween(event, 0, 1))
                    val focusX = (event.getX(0) + event.getX(1)) / 2f
                    val focusY = (event.getY(0) + event.getY(1)) / 2f
                    val newZoom = (initialZoom * currentDistance / initialDistance).coerceIn(1f, maxZoom)
                    val startCell = baseCell * initialZoom
                    val u = (initialFocusX - viewportW / 2f - initialPanX) / startCell
                    val w = (viewportH / 2f + initialPanY - initialFocusY) / startCell
                    zoom = newZoom
                    val newCell = baseCell * zoom
                    panX = focusX - viewportW / 2f - u * newCell
                    panY = focusY - viewportH / 2f + w * newCell
                    if (zoom <= 1.001f) {
                        panX = 0f
                        panY = 0f
                    }
                    clampPan()
                    invalidate()
                    return true
                }

                val dx = event.x - lastX
                val dy = event.y - lastY
                val moved = hypot(event.x - downX, event.y - downY)
                if (!dragging && moved > touchSlop) {
                    dragging = true
                    removeCallbacks(longPressRunnable)
                }
                if (dragging && zoom > 1.001f && !longPressHandled) {
                    panX += dx
                    panY += dy
                    clampPan()
                    invalidate()
                }
                lastX = event.x
                lastY = event.y
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                val newIndex = if (pointerIndex == 0) 1 else 0
                if (newIndex < event.pointerCount) {
                    activePointerId = event.getPointerId(newIndex)
                    lastX = event.getX(newIndex)
                    lastY = event.getY(newIndex)
                }
                pinching = false
                dragging = true
                if (pointerId == activePointerId) activePointerId = -1
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                val duration = System.currentTimeMillis() - downTime
                val moved = hypot(event.x - downX, event.y - downY)
                if (!dragging && !pinching && !longPressHandled && duration < 480L && moved <= touchSlop) {
                    val hit = hitTest(event.x, event.y)
                    if (hit != null) {
                        performClick()
                        onIntersectionTap?.invoke(hit.first, hit.second)
                    }
                }
                resetTouchState()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                resetTouchState()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun resetTouchState() {
        dragging = false
        pinching = false
        longPressHandled = false
        activePointerId = -1
    }

    private fun distanceBetween(event: MotionEvent, indexA: Int, indexB: Int): Float {
        val dx = event.getX(indexA) - event.getX(indexB)
        val dy = event.getY(indexA) - event.getY(indexB)
        return hypot(dx, dy)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }
}