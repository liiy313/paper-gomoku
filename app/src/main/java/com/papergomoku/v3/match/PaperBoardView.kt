package com.papergomoku.v3.match

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.graphics.toArgb
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.v3.theme.PaperColors
import com.papergomoku.v3.theme.PaperPalettes
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * V3「晴纸墨青」现代简约棋盘：
 *  - 与 V2 完全相同的交互语义：点击录入、长按棋子纠错、双指缩放、放大后单指拖动；
 *  - 绘制、命中与 [BoardGeometry] 共用同一套投影，5–40 任意矩形/缩放/拖动均保持坐标精确；
 *  - 不使用木纹或电竞配色：纸白/墨青底、细网格、暖杏推荐细环 + 中心点、低装饰棋子；
 *  - 没有循环脉冲动画，仅按需 invalidate，避免额外 GPU/耗电。
 */
class PaperBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onIntersectionTap: ((x: Int, y: Int) -> Unit)? = null
    /** 长按放大镜的精准提交入口；未提供时兼容沿用普通点击回调。 */
    var onPrecisionPlace: ((x: Int, y: Int) -> Unit)? = null
    var onStoneLongPress: ((x: Int, y: Int) -> Unit)? = null
    var onViewportChanged: ((BoardViewport) -> Unit)? = null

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

    private var viewportW = 0f
    private var viewportH = 0f
    private var baseCell = 0f
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f

    private var palette: BoardPalette = buildPalette(PaperPalettes.Light, false)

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
    private var magnifierActive = false
    private var magnifierTarget: Pair<Int, Int>? = null
    private var magnifierStartTarget: Pair<Int, Int>? = null

    private var initialDistance = 1f
    private var initialZoom = 1f
    private var initialFocusX = 0f
    private var initialFocusY = 0f
    private var initialPanX = 0f
    private var initialPanY = 0f

    private var lastResetSeq = Int.MIN_VALUE
    private var lastFocusSeq = Int.MIN_VALUE

    private val longPressRunnable = Runnable {
        if (!dragging && !pinching && activePointerId != -1 && !longPressHandled) {
            val hit = hitTestAt(downX, downY)
            val st = state
            if (hit != null && st != null && st.inBoard(hit.first, hit.second)) {
                longPressHandled = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (st.stoneAt(hit.first, hit.second) != GameState.EMPTY) {
                    dragging = true
                    onStoneLongPress?.invoke(hit.first, hit.second)
                } else {
                    // 空交叉点长按进入液态放大镜：相对手指起点逐格微调，松手在准星落子。
                    magnifierActive = true
                    magnifierStartTarget = hit
                    magnifierTarget = hit
                    // 一旦进入精细落子，禁止外层 verticalScroll 抢走后续 MOVE / 发 CANCEL。
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                }
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
        setBackgroundColor(AColor.TRANSPARENT)
    }

    fun setTheme(colors: PaperColors, dark: Boolean) {
        val next = buildPalette(colors, dark)
        if (next != palette) {
            palette = next
            invalidate()
        }
    }

    fun bindState(newState: GameState) {
        val sizeChanged = state == null || geometryCols != newState.cols || geometryRows != newState.rows
        state = newState
        geometryCols = newState.cols
        geometryRows = newState.rows
        if (sizeChanged) {
            updateBaseGeometry()
            zoom = 1f
            panX = 0f
            panY = 0f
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

    fun setFocusPoint(point: Pair<Int, Int>?) {
        focusPoint = point
        invalidate()
    }

    /** 候选/复盘定位：缩放到至少 [minZoom] 并把交叉点移到视口中心附近。 */
    fun focusOn(x: Int, y: Int, minZoom: Float = 2.0f) {
        val st = state ?: return
        if (!st.inBoard(x, y)) return
        if (viewportW <= 1f || viewportH <= 1f) {
            post { focusOn(x, y, minZoom) }
            return
        }
        val targetZoom = max(zoom, minZoom.coerceIn(1f, BoardGeometry.MAX_ZOOM))
        val vp = BoardGeometry.focusPan(viewportW, viewportH, st.cols, st.rows, x, y, targetZoom)
        zoom = vp.zoom
        panX = vp.panX
        panY = vp.panY
        focusPoint = x to y
        invalidate()
        notifyViewport()
    }

    fun resetViewport() {
        zoom = 1f
        panX = 0f
        panY = 0f
        invalidate()
        notifyViewport()
    }

    fun applyViewport(viewport: BoardViewport) {
        val st = state ?: return
        if (viewport.cols != 0 && (viewport.cols != st.cols || viewport.rows != st.rows)) return
        zoom = viewport.zoom.coerceIn(1f, BoardGeometry.MAX_ZOOM)
        if (zoom <= 1.001f) {
            zoom = 1f
            panX = 0f
            panY = 0f
        } else {
            val (cx, cy) = BoardGeometry.clampPan(viewportW, viewportH, st.cols, st.rows, zoom, viewport.panX, viewport.panY)
            panX = cx
            panY = cy
        }
        invalidate()
    }

    fun exportViewport(): BoardViewport {
        val st = state
        return BoardViewport(zoom, panX, panY, st?.cols ?: 0, st?.rows ?: 0)
    }

    fun zoomIn() = changeZoomAroundCenter(1.3f)
    fun zoomOut() = changeZoomAroundCenter(1f / 1.3f)
    fun canZoomIn(): Boolean = zoom < BoardGeometry.MAX_ZOOM - 0.01f
    fun canZoomOut(): Boolean = zoom > 1.01f
    fun isZoomed(): Boolean = zoom > 1.01f

    fun currentZoom(): Float = zoom

    /** 与 Compose 状态同步：仅在 resetSeq 变化时复位，避免 Tab 返回时误丢用户缩放。 */
    fun syncResetSeq(seq: Int) {
        if (seq != lastResetSeq) {
            lastResetSeq = seq
            zoom = 1f
            panX = 0f
            panY = 0f
            invalidate()
        }
    }

    /** 与 Compose 状态同步：处理来自分析/复盘页的定位请求。 */
    fun syncFocus(seq: Int, x: Int?, y: Int?, zoomTarget: Float = 1.9f) {
        if (seq != lastFocusSeq) {
            lastFocusSeq = seq
            if (x != null && y != null) {
                val st = state ?: return
                if (!st.inBoard(x, y)) return
                if (zoomTarget <= 1.01f) {
                    zoom = 1f
                    panX = 0f
                    panY = 0f
                    focusPoint = x to y
                    invalidate()
                    notifyViewport()
                } else {
                    focusOn(x, y, zoomTarget)
                }
            } else {
                focusPoint = null
                invalidate()
            }
        }
    }

    private fun changeZoomAroundCenter(factor: Float) {
        val st = state ?: return
        val newZoom = (zoom * factor).coerceIn(1f, BoardGeometry.MAX_ZOOM)
        if (abs(newZoom - zoom) < 0.001f) return
        zoom = newZoom
        if (zoom <= 1.001f) {
            zoom = 1f
            panX = 0f
            panY = 0f
        } else {
            val (cx, cy) = BoardGeometry.clampPan(viewportW, viewportH, st.cols, st.rows, zoom, panX, panY)
            panX = cx
            panY = cy
        }
        invalidate()
        notifyViewport()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewportW = max(1, w).toFloat()
        viewportH = max(1, h).toFloat()
        updateBaseGeometry()
        val st = state
        if (st != null) {
            val (cx, cy) = BoardGeometry.clampPan(viewportW, viewportH, st.cols, st.rows, zoom, panX, panY)
            panX = cx
            panY = cy
        }
        invalidate()
    }

    private fun updateBaseGeometry() {
        val st = state ?: return
        if (viewportW <= 1f || viewportH <= 1f) return
        baseCell = BoardGeometry.baseCell(viewportW, viewportH, st.cols, st.rows)
    }

    internal fun currentLayout(): BoardLayout? {
        val st = state ?: return null
        if (viewportW <= 1f || viewportH <= 1f || baseCell <= 0f) return null
        return BoardLayout(
            viewportW = viewportW,
            viewportH = viewportH,
            cols = st.cols,
            rows = st.rows,
            baseCell = baseCell,
            zoom = zoom,
            panX = panX,
            panY = panY,
        )
    }

    internal fun hitTestAt(px: Float, py: Float): Pair<Int, Int>? {
        val layout = currentLayout() ?: return null
        return BoardGeometry.hitTest(px, py, layout)
    }

    private fun notifyViewport() {
        onViewportChanged?.invoke(exportViewport())
    }

    // ------------------------------------------------------------------ 绘制

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val st = state ?: return
        val layout = currentLayout() ?: return

        // 缩放/拖动后网格与标记坐标可能超出当前视口，必须显式裁剪在棋盘视图内，
        // 避免 AndroidView 宿主在部分绘制路径下把棋盘内容溢出到下方操作栏。
        canvas.save()
        canvas.clipRect(0f, 0f, viewportW, viewportH)
        drawPaperBackground(canvas, st, layout)
        drawGrid(canvas, st, layout)
        drawStarPoints(canvas, st, layout)
        drawCoordinates(canvas, st, layout)
        drawWinBackdrop(canvas, layout)
        drawStones(canvas, st, layout)
        drawThreatMarks(canvas, st, layout)
        drawWinRings(canvas, layout)
        drawCandidates(canvas, st, layout)
        drawRecommendation(canvas, st, layout)
        drawFocusMarker(canvas, st, layout)
        drawMagnifier(canvas, st, layout)
        canvas.restore()
    }

    private fun drawPaperBackground(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val left = BoardGeometry.screenX(-BoardGeometry.MARGIN_CELLS, layout)
        val top = BoardGeometry.screenY(st.rows - 1 + BoardGeometry.MARGIN_CELLS, layout)
        val right = BoardGeometry.screenX(st.cols - 1 + BoardGeometry.MARGIN_CELLS, layout)
        val bottom = BoardGeometry.screenY(-BoardGeometry.MARGIN_CELLS, layout)
        val rect = RectF(left, top, right, bottom)
        val radius = layout.cell * 0.20f
        fillPaint.shader = null
        fillPaint.color = palette.boardPaper
        canvas.drawRoundRect(rect, radius, radius, fillPaint)
    }

    private fun drawGrid(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val cell = layout.cell
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = palette.boardGrid
        strokePaint.strokeWidth = (cell * 0.042f).coerceIn(0.7f * density, 1.5f * density)
        for (x in 0 until st.cols) {
            canvas.drawLine(
                BoardGeometry.screenX(x.toFloat(), layout), BoardGeometry.screenY(0f, layout),
                BoardGeometry.screenX(x.toFloat(), layout), BoardGeometry.screenY((st.rows - 1).toFloat(), layout),
                strokePaint,
            )
        }
        for (y in 0 until st.rows) {
            canvas.drawLine(
                BoardGeometry.screenX(0f, layout), BoardGeometry.screenY(y.toFloat(), layout),
                BoardGeometry.screenX((st.cols - 1).toFloat(), layout), BoardGeometry.screenY(y.toFloat(), layout),
                strokePaint,
            )
        }

        // 每 5 路线与外框略深，兼顾大棋盘辨识；不使用粗木框。
        strokePaint.color = palette.boardGridStrong
        strokePaint.strokeWidth = (cell * 0.065f).coerceIn(1.0f * density, 2.0f * density)
        for (x in 0 until st.cols) {
            if (x == 0 || x == st.cols - 1 || x % 5 == 0) {
                canvas.drawLine(
                    BoardGeometry.screenX(x.toFloat(), layout), BoardGeometry.screenY(0f, layout),
                    BoardGeometry.screenX(x.toFloat(), layout), BoardGeometry.screenY((st.rows - 1).toFloat(), layout),
                    strokePaint,
                )
            }
        }
        for (y in 0 until st.rows) {
            if (y == 0 || y == st.rows - 1 || y % 5 == 0) {
                canvas.drawLine(
                    BoardGeometry.screenX(0f, layout), BoardGeometry.screenY(y.toFloat(), layout),
                    BoardGeometry.screenX((st.cols - 1).toFloat(), layout), BoardGeometry.screenY(y.toFloat(), layout),
                    strokePaint,
                )
            }
        }
    }

    private fun drawStarPoints(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val xs = starPositions(st.cols)
        val ys = starPositions(st.rows)
        if (xs.isEmpty() || ys.isEmpty()) return
        fillPaint.shader = null
        fillPaint.color = palette.starPoint
        val radius = (layout.cell * 0.095f).coerceIn(1.3f * density, 3.4f * density)
        for (x in xs) {
            for (y in ys) {
                canvas.drawCircle(
                    BoardGeometry.screenX(x.toFloat(), layout),
                    BoardGeometry.screenY(y.toFloat(), layout),
                    radius,
                    fillPaint,
                )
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

    private fun drawCoordinates(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val cell = layout.cell
        val step = when {
            cell >= 12.5f * density -> 1
            cell >= 8.2f * density -> 2
            else -> 5
        }
        textPaint.textSize = (cell * 0.39f).coerceIn(6.8f * density, 11f * scaledDensity)
        textPaint.color = palette.coordText
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        val topLineY = BoardGeometry.screenY((st.rows - 1).toFloat(), layout)
        val colBaseline = topLineY - cell * 0.25f - (textPaint.descent() + textPaint.ascent()) / 2f
        var lastDrawnCol = -100
        for (x in 0 until st.cols) {
            val isLast = x == st.cols - 1
            val shouldDraw = x % step == 0 || (isLast && x - lastDrawnCol >= step)
            if (shouldDraw) {
                val label = Coord.columnLabel(x)
                val sx = BoardGeometry.screenX(x.toFloat(), layout)
                if (sx in -cell..(viewportW + cell)) {
                    canvas.drawText(label, sx, colBaseline, textPaint)
                    lastDrawnCol = x
                }
            }
        }

        val leftLineX = BoardGeometry.screenX(0f, layout)
        val rowBaselineOffset = -(textPaint.ascent() + textPaint.descent()) / 2f
        val rowLabelX = leftLineX - cell * 0.48f
        var lastDrawnRow = -100
        for (y in 0 until st.rows) {
            val isLast = y == st.rows - 1
            val shouldDraw = y % step == 0 || (isLast && y - lastDrawnRow >= step)
            if (shouldDraw) {
                val sy = BoardGeometry.screenY(y.toFloat(), layout)
                if (sy in -cell..(viewportH + cell)) {
                    canvas.drawText((y + 1).toString(), rowLabelX, sy + rowBaselineOffset, textPaint)
                    lastDrawnRow = y
                }
            }
        }
    }

    private fun drawWinBackdrop(canvas: Canvas, layout: BoardLayout) {
        val line = winLine ?: return
        if (line.size < 2) return
        val first = line.first()
        val last = line.last()
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = palette.accentSoftLine
        strokePaint.strokeWidth = layout.cell * 0.30f
        canvas.drawLine(
            BoardGeometry.screenX(first.x.toFloat(), layout), BoardGeometry.screenY(first.y.toFloat(), layout),
            BoardGeometry.screenX(last.x.toFloat(), layout), BoardGeometry.screenY(last.y.toFloat(), layout),
            strokePaint,
        )
    }

    private fun drawStones(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val cell = layout.cell
        val radius = cell * 0.415f
        val stoneStroke = max(1f * density, radius * 0.075f)
        for (move in st.history) {
            if (!st.inBoard(move.x, move.y)) continue
            val cx = BoardGeometry.screenX(move.x.toFloat(), layout)
            val cy = BoardGeometry.screenY(move.y.toFloat(), layout)

            fillPaint.shader = null
            fillPaint.color = palette.stoneShadow
            canvas.drawCircle(cx + radius * 0.06f, cy + radius * 0.10f, radius * 1.01f, fillPaint)

            if (move.color == GameState.BLACK) {
                fillPaint.color = palette.blackStone
                canvas.drawCircle(cx, cy, radius, fillPaint)
                fillPaint.color = palette.blackHighlight
                canvas.drawCircle(cx - radius * 0.18f, cy - radius * 0.22f, radius * 0.82f, fillPaint)
                fillPaint.color = palette.blackStone
                canvas.drawCircle(cx, cy, radius * 0.78f, fillPaint)
                fillPaint.color = palette.blackSpecular
                canvas.drawCircle(cx - radius * 0.28f, cy - radius * 0.32f, radius * 0.16f, fillPaint)
                strokePaint.shader = null
                strokePaint.pathEffect = null
                strokePaint.color = palette.blackRim
                strokePaint.strokeWidth = max(0.8f * density, radius * 0.06f)
                canvas.drawCircle(cx, cy, radius - stoneStroke * 0.25f, strokePaint)
            } else {
                fillPaint.color = palette.whiteStone
                canvas.drawCircle(cx, cy, radius, fillPaint)
                fillPaint.color = palette.whiteShade
                canvas.drawCircle(cx + radius * 0.12f, cy + radius * 0.16f, radius * 0.83f, fillPaint)
                fillPaint.color = palette.whiteStone
                canvas.drawCircle(cx - radius * 0.08f, cy - radius * 0.10f, radius * 0.76f, fillPaint)
                strokePaint.shader = null
                strokePaint.pathEffect = null
                strokePaint.color = palette.whiteStroke
                strokePaint.strokeWidth = stoneStroke
                canvas.drawCircle(cx, cy, radius - stoneStroke * 0.35f, strokePaint)
            }
        }

        val last = st.history.lastOrNull() ?: return
        if (!st.inBoard(last.x, last.y)) return
        val lx = BoardGeometry.screenX(last.x.toFloat(), layout) + radius * 0.66f
        val ly = BoardGeometry.screenY(last.y.toFloat(), layout) - radius * 0.66f
        val dot = max(2.0f * density, radius * 0.15f)
        fillPaint.shader = null
        fillPaint.color = palette.boardPaper
        canvas.drawCircle(lx, ly, dot + 1.2f * density, fillPaint)
        fillPaint.color = palette.lastMove
        canvas.drawCircle(lx, ly, dot, fillPaint)
    }

    private fun drawThreatMarks(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val cell = layout.cell
        val radius = cell * 0.42f
        strokePaint.shader = null
        strokePaint.pathEffect = null
        for ((x, y) in mustBlock) {
            if (!st.inBoard(x, y) || st.stoneAt(x, y) != GameState.EMPTY) continue
            val cx = BoardGeometry.screenX(x.toFloat(), layout)
            val cy = BoardGeometry.screenY(y.toFloat(), layout)
            strokePaint.color = palette.danger
            strokePaint.strokeWidth = (cell * 0.085f).coerceIn(1.5f * density, 3.2f * density)
            canvas.drawCircle(cx, cy, radius, strokePaint)
            val d = radius * 0.45f
            canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint)
            canvas.drawLine(cx - d, cy + d, cx + d, cy - d, strokePaint)
        }
        for ((x, y) in dangerPoints) {
            if (!st.inBoard(x, y) || st.stoneAt(x, y) != GameState.EMPTY) continue
            if (mustBlock.any { it.first == x && it.second == y }) continue
            val cx = BoardGeometry.screenX(x.toFloat(), layout)
            val cy = BoardGeometry.screenY(y.toFloat(), layout)
            strokePaint.color = palette.warning
            strokePaint.strokeWidth = (cell * 0.06f).coerceIn(1.2f * density, 2.4f * density)
            strokePaint.pathEffect = DashPathEffect(floatArrayOf(3.5f * density, 3f * density), 0f)
            canvas.drawCircle(cx, cy, radius * 0.86f, strokePaint)
            strokePaint.pathEffect = null
        }
    }

    private fun drawWinRings(canvas: Canvas, layout: BoardLayout) {
        val line = winLine ?: return
        if (line.isEmpty()) return
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = palette.accent
        strokePaint.strokeWidth = max(2.0f * density, layout.cell * 0.085f)
        val radius = layout.cell * 0.47f
        for (m in line) {
            canvas.drawCircle(
                BoardGeometry.screenX(m.x.toFloat(), layout),
                BoardGeometry.screenY(m.y.toFloat(), layout),
                radius,
                strokePaint,
            )
        }
    }

    private fun drawCandidates(canvas: Canvas, st: GameState, layout: BoardLayout) {
        if (candidates.isEmpty()) return
        val cell = layout.cell
        for (c in candidates.sortedBy { it.rank }) {
            if (!st.inBoard(c.x, c.y) || st.stoneAt(c.x, c.y) != GameState.EMPTY) continue
            val cx = BoardGeometry.screenX(c.x.toFloat(), layout)
            val cy = BoardGeometry.screenY(c.y.toFloat(), layout)
            val bg = when (c.rank) {
                1 -> palette.recommend
                2 -> palette.accentSoft
                else -> palette.candidateThirdBg
            }
            val fg = when (c.rank) {
                1 -> palette.onRecommend
                2 -> palette.onAccentSoft
                else -> palette.candidateThirdFg
            }
            val ring = when (c.rank) {
                1 -> 0
                2 -> palette.accent
                else -> palette.coordText
            }
            val radius = (cell * 0.30f).coerceAtLeast(5f * density).coerceAtMost(11f * density)
            fillPaint.shader = null
            fillPaint.color = bg
            fillPaint.alpha = 242
            canvas.drawCircle(cx, cy, radius, fillPaint)
            fillPaint.alpha = 255
            if (ring != 0) {
                strokePaint.shader = null
                strokePaint.pathEffect = null
                strokePaint.color = ring
                strokePaint.strokeWidth = max(1.1f * density, cell * 0.055f)
                canvas.drawCircle(cx, cy, radius, strokePaint)
            }
            boldTextPaint.textSize = (radius * 1.22f).coerceIn(8f * density, 12.5f * density)
            boldTextPaint.color = fg
            val baseline = cy - (boldTextPaint.descent() + boldTextPaint.ascent()) / 2f
            canvas.drawText(c.rank.toString(), cx, baseline, boldTextPaint)
        }
    }

    private fun isRecommendationMarkable(st: GameState, rec: Recommendation): Boolean {
        if (!st.inBoard(rec.x, rec.y)) return false
        val stone = st.stoneAt(rec.x, rec.y)
        return stone == GameState.EMPTY || stone == rec.color
    }

    private fun drawRecommendation(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val rec = recommendation ?: return
        if (!isRecommendationMarkable(st, rec)) return
        val cell = layout.cell
        val cx = BoardGeometry.screenX(rec.x.toFloat(), layout)
        val cy = BoardGeometry.screenY(rec.y.toFloat(), layout)
        val radius = cell * 0.415f
        val placed = st.stoneAt(rec.x, rec.y) == rec.color
        fillPaint.shader = null
        strokePaint.shader = null
        strokePaint.pathEffect = null

        // 不使用文字胶囊遮挡棋盘：用玻璃高光与光环标出 AI 刚下的/推荐的落点。
        if (placed) {
            val haloRadius = radius * 1.55f
            fillPaint.shader = RadialGradient(
                cx,
                cy,
                haloRadius,
                intArrayOf(
                    withAlpha(palette.recommend, 0x48),
                    withAlpha(AColor.WHITE, 0x42),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, haloRadius, fillPaint)
            fillPaint.shader = null
            // 外层玻璃高光圆环 + 内层暖杏细环，像一颗被柔光包住的刚落子。
            strokePaint.color = withAlpha(AColor.WHITE, 0xD8)
            strokePaint.strokeWidth = max(1.4f * density, cell * 0.072f)
            canvas.drawCircle(cx, cy, radius * 1.24f, strokePaint)
            strokePaint.color = withAlpha(palette.recommend, 0xC8)
            strokePaint.strokeWidth = max(1.4f * density, cell * 0.070f)
            canvas.drawCircle(cx, cy, radius * 1.10f, strokePaint)
            val arcRect = RectF(
                cx - radius * 1.24f,
                cy - radius * 1.24f,
                cx + radius * 1.24f,
                cy + radius * 1.24f,
            )
            strokePaint.color = withAlpha(AColor.WHITE, 0xF2)
            strokePaint.strokeWidth = max(1.6f * density, cell * 0.08f)
            canvas.drawArc(arcRect, 202f, 76f, false, strokePaint)
        } else {
            // 尚未落子的推荐点：半透明玻璃光斑 + 双层细环，中心点提示可下位置。
            val haloRadius = cell * 0.72f
            fillPaint.shader = RadialGradient(
                cx,
                cy,
                haloRadius,
                intArrayOf(
                    withAlpha(palette.recommend, 0x42),
                    withAlpha(AColor.WHITE, 0x28),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, haloRadius, fillPaint)
            fillPaint.shader = null
            fillPaint.color = withAlpha(AColor.WHITE, 0x70)
            canvas.drawCircle(cx, cy, radius * 1.04f, fillPaint)
            strokePaint.color = withAlpha(AColor.WHITE, 0xE6)
            strokePaint.strokeWidth = max(1.4f * density, cell * 0.072f)
            canvas.drawCircle(cx, cy, radius * 1.10f, strokePaint)
            strokePaint.color = withAlpha(palette.recommend, 0xC8)
            strokePaint.strokeWidth = max(1.4f * density, cell * 0.075f)
            canvas.drawCircle(cx, cy, radius * 0.86f, strokePaint)
            fillPaint.color = palette.recommend
            canvas.drawCircle(cx, cy, max(2.6f * density, radius * 0.24f), fillPaint)
            fillPaint.color = palette.boardPaper
            canvas.drawCircle(cx, cy, max(1.0f * density, radius * 0.09f), fillPaint)
        }
    }

    private fun drawFocusMarker(canvas: Canvas, st: GameState, layout: BoardLayout) {
        val p = focusPoint ?: return
        if (!st.inBoard(p.first, p.second)) return
        val cx = BoardGeometry.screenX(p.first.toFloat(), layout)
        val cy = BoardGeometry.screenY(p.second.toFloat(), layout)
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = palette.accent
        strokePaint.strokeWidth = (layout.cell * 0.09f).coerceIn(1.6f * density, 3.2f * density)
        canvas.drawCircle(cx, cy, layout.cell * 0.62f, strokePaint)
    }

    /** 长按空交叉点后的液态放大镜：5×5 局部放大、十字准星与坐标提示，松手落子。 */
    private fun drawMagnifier(canvas: Canvas, st: GameState, layout: BoardLayout) {
        if (!magnifierActive) return
        val target = magnifierTarget ?: return
        if (!st.inBoard(target.first, target.second)) return
        val cell = layout.cell
        val tx = BoardGeometry.screenX(target.first.toFloat(), layout)
        val ty = BoardGeometry.screenY(target.second.toFloat(), layout)
        val lensR = (cell * 3.0f).coerceIn(52f * density, 66f * density)
        val margin = 7f * density
        val minCenter = lensR + margin
        val centerX = tx.coerceIn(minCenter, max(minCenter, viewportW - minCenter))
        // 圆窗位于手指上方；圆窗中心与棋盘小环都表示同一个 target，不再用长引导线制造第二个视觉中心。
        val centerY = (ty - lensR * 1.45f)
            .coerceIn(minCenter, max(minCenter, viewportH - minCenter))

        // 轻量纸面圆镜：只保留柔和落影，去掉厚重玻璃光晕。
        fillPaint.shader = null
        fillPaint.color = 0x18000000
        canvas.drawCircle(centerX, centerY + 4.5f * density, lensR, fillPaint)
        // 关键：先恢复 Paint 不透明度，再挂 RadialGradient，否则阴影的 0x30 alpha 会把气泡底染灰。
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = RadialGradient(
            centerX,
            centerY,
            lensR,
            intArrayOf(
                withAlpha(palette.boardPaper, 0xFA),
                withAlpha(AColor.WHITE, 0xF2),
                withAlpha(palette.boardPaper, 0xEC),
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(centerX, centerY, lensR, fillPaint)
        fillPaint.shader = null

        val clipPath = Path().apply {
            addCircle(centerX, centerY, lensR - 2f * density, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)
        // 5×5 网格完整落入圆盘；格距按对角线两颗棋子也能容纳计算。
        val miniCell = lensR * 0.30f
        val gridLines = 2
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.strokeWidth = max(0.9f * density, 1.0f * density)
        for (i in -gridLines..gridLines) {
            strokePaint.color = withAlpha(palette.boardGrid, 0xC4)
            strokePaint.strokeWidth = 1.0f * density
            canvas.drawLine(
                centerX + i * miniCell, centerY - lensR,
                centerX + i * miniCell, centerY + lensR,
                strokePaint,
            )
            canvas.drawLine(
                centerX - lensR, centerY + i * miniCell,
                centerX + lensR, centerY + i * miniCell,
                strokePaint,
            )
        }

        // 只画放大窗口附近的真实棋子，保持与棋盘状态一致。
        val stoneR = miniCell * 0.415f
        for (m in st.history) {
            val dx = m.x - target.first
            val dy = m.y - target.second
            if (abs(dx) > gridLines || abs(dy) > gridLines) continue
            val sx = centerX + dx * miniCell
            // 棋盘 y 向上递增、屏幕 y 向下递增；放大窗不能上下镜像。
            val sy = centerY - dy * miniCell
            fillPaint.color = withAlpha(palette.stoneShadow, 0x90)
            canvas.drawCircle(sx + stoneR * 0.06f, sy + stoneR * 0.1f, stoneR * 1.02f, fillPaint)
            if (m.color == GameState.BLACK) {
                fillPaint.color = palette.blackStone
                canvas.drawCircle(sx, sy, stoneR, fillPaint)
                fillPaint.color = palette.blackHighlight
                canvas.drawCircle(sx - stoneR * 0.16f, sy - stoneR * 0.2f, stoneR * 0.58f, fillPaint)
                fillPaint.color = palette.blackStone
                canvas.drawCircle(sx, sy, stoneR * 0.82f, fillPaint)
            } else {
                fillPaint.color = palette.whiteStone
                canvas.drawCircle(sx, sy, stoneR, fillPaint)
                strokePaint.color = palette.whiteStroke
                strokePaint.strokeWidth = max(1.0f * density, stoneR * 0.12f)
                canvas.drawCircle(sx, sy, stoneR - 0.5f * density, strokePaint)
            }
        }
        canvas.restore()

        // 中心只画短准星，不再让两条粗线横穿整个圆镜。
        val gap = 5f * density
        val arm = 13f * density
        strokePaint.shader = null
        strokePaint.pathEffect = null
        strokePaint.color = withAlpha(palette.accent, 0xE8)
        strokePaint.strokeWidth = 1.25f * density
        strokePaint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(centerX - arm, centerY, centerX - gap, centerY, strokePaint)
        canvas.drawLine(centerX + gap, centerY, centerX + arm, centerY, strokePaint)
        canvas.drawLine(centerX, centerY - arm, centerX, centerY - gap, strokePaint)
        canvas.drawLine(centerX, centerY + gap, centerX, centerY + arm, strokePaint)
        strokePaint.strokeWidth = 1.25f * density
        canvas.drawCircle(centerX, centerY, 4.5f * density, strokePaint)
        fillPaint.color = palette.recommend
        canvas.drawCircle(centerX, centerY, 2.0f * density, fillPaint)

        // 单层细边，取消白色双环和高光弧。
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.color = withAlpha(palette.accent, 0x38)
        strokePaint.strokeWidth = 1.0f * density
        canvas.drawCircle(centerX, centerY, lensR - 0.5f * density, strokePaint)

        // 棋盘上的同一目标仅用小环确认，避免与圆镜中心争夺注意力。
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.pathEffect = null
        strokePaint.shader = null
        strokePaint.color = withAlpha(palette.accent, 0xD0)
        strokePaint.strokeWidth = 1.2f * density
        canvas.drawCircle(tx, ty, (cell * 0.20f).coerceAtMost(6f * density), strokePaint)
        fillPaint.shader = null
        fillPaint.color = palette.recommend
        canvas.drawCircle(tx, ty, 2.0f * density, fillPaint)

        // 坐标标签移到圆镜外侧，使用纸面底与墨青文字，不再用厚重深色胶囊遮住网格。
        val occupied = st.stoneAt(target.first, target.second) != GameState.EMPTY
        val label = if (occupied) {
            "${Coord.name(target.first, target.second)} · 已有棋子"
        } else {
            "${Coord.name(target.first, target.second)} · 松手落子"
        }
        boldTextPaint.textSize = 9.5f * density
        boldTextPaint.color = palette.accent
        val textW = boldTextPaint.measureText(label)
        val pillW = textW + 16f * density
        val pillH = 20f * density
        val pillLeft = (centerX - pillW / 2f).coerceIn(margin, max(margin, viewportW - pillW - margin))
        val preferredTop = centerY - lensR - pillH - 6f * density
        val belowTop = (centerY + lensR + 5f * density)
            .coerceAtMost(max(margin, viewportH - pillH - margin))
        val pillTop = if (preferredTop >= margin) preferredTop else belowTop
        fillPaint.shader = null
        fillPaint.color = withAlpha(palette.boardPaper, 0xFA)
        val pillRect = RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, fillPaint)
        strokePaint.shader = null
        strokePaint.color = withAlpha(palette.accent, 0x30)
        strokePaint.strokeWidth = 1.0f * density
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, strokePaint)
        val baseline = pillTop + (pillH - (boldTextPaint.descent() + boldTextPaint.ascent())) / 2f
        canvas.drawText(label, pillLeft + pillW / 2f, baseline, boldTextPaint)
    }

    // ------------------------------------------------------------------ 触摸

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
                magnifierActive = false
                magnifierTarget = null
                magnifierStartTarget = null
                parent?.requestDisallowInterceptTouchEvent(false)
                initialPanX = panX
                initialPanY = panY
                initialFocusX = event.x
                initialFocusY = event.y
                postDelayed(longPressRunnable, 560L)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // 精细落子期间额外手指不参与，不取消第一根手指正在控制的目标。
                if (magnifierActive) return true
                if (event.pointerCount >= 2) {
                    removeCallbacks(longPressRunnable)
                    parent?.requestDisallowInterceptTouchEvent(true)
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
                val st = state ?: return true
                if (magnifierActive) {
                    val origin = magnifierStartTarget ?: return true
                    val cell = currentLayout()?.cell ?: return true
                    if (cell <= 0f) return true
                    // 相对位移逐格微调：手指离开交点/棋盘留白也持续有效，边界仅夹紧目标。
                    val stepX = ((event.x - downX) / cell).roundToInt()
                    val stepY = ((event.y - downY) / cell).roundToInt()
                    val hit = (
                        (origin.first + stepX).coerceIn(0, st.cols - 1) to
                            (origin.second - stepY).coerceIn(0, st.rows - 1)
                        )
                    if (magnifierTarget != hit) {
                        magnifierTarget = hit
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        invalidate()
                    }
                    return true
                }
                if (event.pointerCount >= 2) {
                    if (!pinching) {
                        parent?.requestDisallowInterceptTouchEvent(true)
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
                    val vp = BoardGeometry.zoomAroundPoint(
                        viewportW, viewportH, st.cols, st.rows,
                        initialZoom, initialPanX, initialPanY,
                        initialFocusX, initialFocusY,
                        currentDistance / initialDistance,
                    )
                    zoom = vp.zoom
                    panX = vp.panX
                    panY = vp.panY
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
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val (cx, cy) = BoardGeometry.clampPan(
                        viewportW, viewportH, st.cols, st.rows,
                        zoom, panX + dx, panY + dy,
                    )
                    panX = cx
                    panY = cy
                    invalidate()
                }
                lastX = event.x
                lastY = event.y
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (magnifierActive) return true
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
                notifyViewport()
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                val st = state
                if (magnifierActive) {
                    val target = magnifierTarget
                    val canPlace = target != null &&
                        st?.inBoard(target.first, target.second) == true &&
                        st.stoneAt(target.first, target.second) == GameState.EMPTY
                    magnifierActive = false
                    magnifierTarget = null
                    magnifierStartTarget = null
                    // 松手位置只负责结束手势；落点永远取放大镜准星，不再被 released==null 吞掉。
                    if (target != null && canPlace) {
                        performClick()
                        val callback = onPrecisionPlace ?: onIntersectionTap
                        callback?.invoke(target.first, target.second)
                    }
                    resetTouchState()
                    invalidate()
                    return true
                }
                val duration = System.currentTimeMillis() - downTime
                val moved = hypot(event.x - downX, event.y - downY)
                if (!dragging && !pinching && !longPressHandled && duration < 480L && moved <= touchSlop) {
                    val hit = hitTestAt(event.x, event.y)
                    if (hit != null) {
                        performClick()
                        onIntersectionTap?.invoke(hit.first, hit.second)
                    }
                }
                if (dragging || pinching) notifyViewport()
                resetTouchState()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragging || pinching) notifyViewport()
                magnifierActive = false
                magnifierTarget = null
                resetTouchState()
                invalidate()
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
        parent?.requestDisallowInterceptTouchEvent(false)
        dragging = false
        pinching = false
        longPressHandled = false
        activePointerId = -1
        magnifierStartTarget = null
    }

    /** 测试用：确认放大镜不会残留到下一次触摸。 */
    internal fun isMagnifierActiveForTest(): Boolean = magnifierActive

    internal fun magnifierTargetForTest(): Pair<Int, Int>? = magnifierTarget

    private fun distanceBetween(event: MotionEvent, indexA: Int, indexB: Int): Float {
        val dx = event.getX(indexA) - event.getX(indexB)
        val dy = event.getY(indexA) - event.getY(indexB)
        return hypot(dx, dy)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ 调色板

    private data class BoardPalette(
        val boardPaper: Int,
        val boardGrid: Int,
        val boardGridStrong: Int,
        val starPoint: Int,
        val coordText: Int,
        val blackStone: Int,
        val blackHighlight: Int,
        val blackSpecular: Int,
        val blackRim: Int,
        val whiteStone: Int,
        val whiteShade: Int,
        val whiteStroke: Int,
        val stoneShadow: Int,
        val lastMove: Int,
        val recommend: Int,
        val onRecommend: Int,
        val accent: Int,
        val accentSoftLine: Int,
        val accentSoft: Int,
        val onAccentSoft: Int,
        val candidateThirdBg: Int,
        val candidateThirdFg: Int,
        val danger: Int,
        val warning: Int,
    )

    private fun buildPalette(colors: PaperColors, dark: Boolean): BoardPalette {
        val paper = colors.boardPaper.toArgb()
        val black = colors.blackStone.toArgb()
        val white = colors.whiteStone.toArgb()
        val stroke = colors.stoneStroke.toArgb()
        val grid = colors.boardGrid.toArgb()
        val accent = colors.accent.toArgb()
        return BoardPalette(
            boardPaper = paper,
            boardGrid = withAlpha(grid, if (dark) 0xD8 else 0xE2),
            boardGridStrong = withAlpha(grid, 0xFF),
            starPoint = withAlpha(colors.coordText.toArgb(), 0xD0),
            coordText = withAlpha(colors.coordText.toArgb(), 0xE8),
            blackStone = black,
            blackHighlight = blend(black, AColor.WHITE, if (dark) 0.30f else 0.20f),
            blackSpecular = withAlpha(AColor.WHITE, if (dark) 0x40 else 0x30),
            blackRim = if (dark) withAlpha(stroke, 0xB0) else withAlpha(blend(black, AColor.WHITE, 0.25f), 0x90),
            whiteStone = white,
            whiteShade = blend(white, AColor.BLACK, if (dark) 0.10f else 0.06f),
            whiteStroke = withAlpha(stroke, 0xFF),
            stoneShadow = if (dark) 0x33000000 else 0x24000000,
            lastMove = colors.lastMove.toArgb(),
            recommend = colors.recommend.toArgb(),
            onRecommend = 0xFF1B1208.toInt(),
            accent = accent,
            accentSoft = colors.accentSoft.toArgb(),
            onAccentSoft = colors.onAccentSoft.toArgb(),
            accentSoftLine = withAlpha(accent, 0x48),
            candidateThirdBg = colors.surfaceMuted.toArgb(),
            candidateThirdFg = colors.textPrimary.toArgb(),
            danger = colors.danger.toArgb(),
            warning = colors.warning.toArgb(),
        )
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun blend(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val a = AColor.alpha(from)
        val r = (AColor.red(from) * (1f - f) + AColor.red(to) * f).roundToInt().coerceIn(0, 255)
        val g = (AColor.green(from) * (1f - f) + AColor.green(to) * f).roundToInt().coerceIn(0, 255)
        val b = (AColor.blue(from) * (1f - f) + AColor.blue(to) * f).roundToInt().coerceIn(0, 255)
        return AColor.argb(a, r, g, b)
    }
}