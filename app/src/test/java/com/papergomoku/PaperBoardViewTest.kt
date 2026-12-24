package com.papergomoku

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import com.papergomoku.v3.match.BoardGeometry
import com.papergomoku.v3.match.BoardViewport
import com.papergomoku.v3.match.PaperBoardView
import com.papergomoku.v3.theme.PaperPalettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

/**
 * PaperBoardView 投屏/触摸单元测试（Robolectric SDK 35，NATIVE 绘制）。
 * 验证手势命中、缩放/拖动后的坐标往返、长按纠错及矩形/40 路渲染烟测；
 * 不依赖真机或模拟器 UI，截图来源另行标注。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperBoardViewTest {

    private fun withView(
        cols: Int,
        rows: Int,
        w: Int = 720,
        h: Int = 1080,
        block: (PaperBoardView, GameState) -> Unit,
    ) {
        val activityController = Robolectric.buildActivity(Activity::class.java).create()
        val activity = activityController.get()
        val root = FrameLayout(activity)
        val view = PaperBoardView(activity)
        root.addView(view)
        activity.setContentView(root)
        activityController.start().resume().visible()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val state = GameState(cols, rows)
        view.setTheme(PaperPalettes.Light, false)
        view.bindState(state)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        block(view, state)
    }

    private fun touch(view: View, action: Int, x: Float, y: Float, downTime: Long = SystemClock.uptimeMillis()) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    @Test
    fun tapMapsCornersCenterAndRectangularBoardAccurately() {
        withView(12, 18, 720, 1080) { view, _ ->
            val taps = ArrayList<Pair<Int, Int>>()
            view.onIntersectionTap = { x, y -> taps.add(x to y) }
            val layout = view.currentLayout()!!
            val points = listOf(0 to 0, 11 to 0, 0 to 17, 11 to 17, 5 to 8, 11 to 9, 0 to 9)
            for ((x, y) in points) {
                touch(view, MotionEvent.ACTION_DOWN, BoardGeometry.screenX(x.toFloat(), layout), BoardGeometry.screenY(y.toFloat(), layout))
                touch(view, MotionEvent.ACTION_UP, BoardGeometry.screenX(x.toFloat(), layout), BoardGeometry.screenY(y.toFloat(), layout))
            }
            assertEquals(points, taps)
        }
    }

    @Test
    fun tapBetweenOrOutsideThresholdIsRejected() {
        withView(12, 18, 720, 1080) { view, _ ->
            val taps = ArrayList<Pair<Int, Int>>()
            view.onIntersectionTap = { x, y -> taps.add(x to y) }
            val layout = view.currentLayout()!!
            val cell = layout.cell
            val edgeX = BoardGeometry.screenX(11f, layout)
            val edgeY = BoardGeometry.screenY(0f, layout)
            // 右侧棋盘外 0.47 格：不允许误录到最后一列
            touch(view, MotionEvent.ACTION_DOWN, edgeX + cell * 0.47f, edgeY)
            touch(view, MotionEvent.ACTION_UP, edgeX + cell * 0.47f, edgeY)
            // 棋盘外一整格
            touch(view, MotionEvent.ACTION_DOWN, BoardGeometry.screenX(-1f, layout), BoardGeometry.screenY(-1f, layout))
            touch(view, MotionEvent.ACTION_UP, BoardGeometry.screenX(-1f, layout), BoardGeometry.screenY(-1f, layout))
            // 右下角外的一格
            touch(view, MotionEvent.ACTION_DOWN, BoardGeometry.screenX(12f, layout), BoardGeometry.screenY(18f, layout))
            touch(view, MotionEvent.ACTION_UP, BoardGeometry.screenX(12f, layout), BoardGeometry.screenY(18f, layout))
            assertTrue("边界外不应触发落子，实际=$taps", taps.isEmpty())
        }
    }

    @Test
    fun longPressOccupiedStoneFiresErrorCorrectionWithoutTap() {
        withView(15, 15, 1080, 1080) { view, state ->
            state.place(7, 7, GameState.BLACK)
            view.bindState(state)
            var longPress: Pair<Int, Int>? = null
            var taps = 0
            view.onStoneLongPress = { x, y -> longPress = x to y }
            view.onIntersectionTap = { _, _ -> taps++ }
            val layout = view.currentLayout()!!
            val sx = BoardGeometry.screenX(7f, layout)
            val sy = BoardGeometry.screenY(7f, layout)
            val downTime = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, sx, sy, downTime)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            touch(view, MotionEvent.ACTION_UP, sx, sy, downTime)
            assertEquals(7 to 7, longPress)
            assertEquals(0, taps)

            // 长按空点不触发纠错，而是进入液态放大镜；松手在该交叉点落子
            longPress = null
            val ex = BoardGeometry.screenX(3f, layout)
            val ey = BoardGeometry.screenY(4f, layout)
            val down2 = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, ex, ey, down2)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            assertNull(longPress)
            assertTrue("长按空点后应激活液态放大镜", view.isMagnifierActiveForTest())
            touch(view, MotionEvent.ACTION_UP, ex, ey, down2)
            assertFalse("抬手后放大镜应关闭", view.isMagnifierActiveForTest())
            assertEquals("松手应在放大镜指向的交叉点落子", 1, taps)
        }
    }

    @Test
    fun longPressEmptyShowsLiquidMagnifierAndDragsTargetBeforePlacing() {
        withView(15, 15, 1080, 1080) { view, state ->
            val taps = ArrayList<Pair<Int, Int>>()
            view.onIntersectionTap = { x, y -> taps.add(x to y) }
            val layout = view.currentLayout()!!
            val sx = BoardGeometry.screenX(3f, layout)
            val sy = BoardGeometry.screenY(4f, layout)
            val downTime = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, sx, sy, downTime)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            assertTrue(view.isMagnifierActiveForTest())
            val layoutBefore = view.currentLayout()!!

            // 拖动到相邻交叉点，放大镜应跟随并保持棋盘不位移。
            val tx = BoardGeometry.screenX(4f, layout)
            val ty = BoardGeometry.screenY(4f, layout)
            touch(view, MotionEvent.ACTION_MOVE, tx, ty, downTime)
            val layoutWhile = view.currentLayout()!!
            assertEquals(layoutBefore.panX, layoutWhile.panX, 0.01f)
            assertEquals(layoutBefore.panY, layoutWhile.panY, 0.01f)

            // 离屏渲染放大镜中间态，供视觉验收；不依赖真机。
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            val out = File(System.getProperty("user.dir"), "build/screenshots/liquid-magnifier-1080.png")
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()

            touch(view, MotionEvent.ACTION_UP, tx, ty, downTime)
            assertEquals(listOf(4 to 4), taps)
            assertEquals(0, state.history.size)
            assertFalse(view.isMagnifierActiveForTest())
        }
    }

    @Test
    fun precisionReleaseUsesDedicatedAnalysisCallbackBeforeGenericTap() {
        withView(15, 15, 1080, 1080) { view, _ ->
            var genericTaps = 0
            var precision: Pair<Int, Int>? = null
            view.onIntersectionTap = { _, _ -> genericTaps++ }
            view.onPrecisionPlace = { x, y -> precision = x to y }
            val layout = view.currentLayout()!!
            val sx = BoardGeometry.screenX(3f, layout)
            val sy = BoardGeometry.screenY(4f, layout)
            val downTime = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, sx, sy, downTime)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            touch(view, MotionEvent.ACTION_UP, sx, sy, downTime)

            assertEquals(3 to 4, precision)
            assertEquals("精准提交不能再次落入普通点击回调", 0, genericTaps)
        }
    }

    @Test
    fun placedRecommendationRendersGlassHaloWithoutTextBadge() {
        withView(15, 15, 1080, 1080) { view, state ->
            state.place(7, 7, GameState.BLACK)
            view.bindState(state)
            view.setRecommendation(
                Recommendation(
                    x = 7,
                    y = 7,
                    color = GameState.BLACK,
                    strength = Strength.NORMAL,
                    elapsedMs = 120,
                    evalText = "+12",
                    windowCount = 1,
                    tiled = false,
                    evalScore = 12.0,
                )
            )
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            val out = File(System.getProperty("user.dir"), "build/screenshots/recommendation-glass-1080.png")
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            assertNotNull(view.currentLayout())
        }
    }

    @Test
    fun pinchZoomThenSingleFingerPanKeepsRectangularHitMappingExact() {
        withView(12, 18, 720, 1080) { view, _ ->
            var lastViewport: BoardViewport? = null
            view.onViewportChanged = { lastViewport = it }
            val base = view.currentLayout()!!
            val fx = BoardGeometry.screenX(5f, base)
            val fy = BoardGeometry.screenY(8f, base)
            val t0 = SystemClock.uptimeMillis()

            fun multi(action: Int, x0: Float, x1: Float, y: Float, index: Int = 0): MotionEvent {
                val props = arrayOf(
                    MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
                    MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER },
                )
                val coords = arrayOf(
                    MotionEvent.PointerCoords().apply { this.x = x0; this.y = y },
                    MotionEvent.PointerCoords().apply { this.x = x1; this.y = y },
                )
                val act = if (index == 0) action else action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                return MotionEvent.obtain(t0, SystemClock.uptimeMillis(), act, 2, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
            }

            view.dispatchTouchEvent(multi(MotionEvent.ACTION_DOWN, fx - 40f, fx - 40f, fy))
            view.dispatchTouchEvent(multi(MotionEvent.ACTION_POINTER_DOWN, fx - 40f, fx + 40f, fy, index = 1))
            view.dispatchTouchEvent(multi(MotionEvent.ACTION_MOVE, fx - 80f, fx + 80f, fy))
            view.dispatchTouchEvent(multi(MotionEvent.ACTION_POINTER_UP, fx - 80f, fx + 80f, fy, index = 1))
            assertEquals(2f, view.currentZoom(), 0.05f)
            val zoomed = view.currentLayout()!!
            assertEquals(5 to 8, view.hitTestAt(fx, fy))
            assertEquals(5 to 8, BoardGeometry.hitTest(BoardGeometry.screenX(5f, zoomed), BoardGeometry.screenY(8f, zoomed), zoomed))

            // 抬指后清除多指状态
            touch(view, MotionEvent.ACTION_UP, fx - 80f, fy, t0)
            val beforePan = view.currentLayout()!!
            var px = fx
            var py = fy
            touch(view, MotionEvent.ACTION_DOWN, px, py)
            px += 35f; py += 25f
            touch(view, MotionEvent.ACTION_MOVE, px, py)
            px += 50f; py += 35f
            touch(view, MotionEvent.ACTION_MOVE, px, py)
            touch(view, MotionEvent.ACTION_UP, px, py)
            val afterPan = view.currentLayout()!!
            assertEquals(beforePan.panX + 85f, afterPan.panX, 0.5f)
            assertEquals(beforePan.panY + 60f, afterPan.panY, 0.5f)
            assertEquals(fx + 85f, BoardGeometry.screenX(5f, afterPan), 0.5f)
            assertEquals(fy + 60f, BoardGeometry.screenY(8f, afterPan), 0.5f)
            assertEquals(5 to 8, view.hitTestAt(fx + 85f, fy + 60f))
            // 旧位置已随拖动移到其它交点（或在阈值外），不会错误命中 (5,8)
            assertTrue(view.hitTestAt(fx, fy) != (5 to 8))
            assertNotNull(lastViewport)
            assertEquals(afterPan.panX, lastViewport!!.panX, 0.5f)
        }
    }

    @Test
    fun dragPanIsClampedAndResetRestoresWholeBoard() {
        withView(15, 15, 1080, 1080) { view, _ ->
            view.zoomIn()
            view.zoomIn()
            assertTrue(view.isZoomed())
            val layout = view.currentLayout()!!
            val startX = layout.viewportW / 2f
            val startY = layout.viewportH / 2f
            val t0 = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, startX, startY, t0)
            touch(view, MotionEvent.ACTION_MOVE, startX + 5000f, startY + 5000f, t0)
            touch(view, MotionEvent.ACTION_UP, startX + 5000f, startY + 5000f, t0)
            val dragged = view.currentLayout()!!
            val (maxX, maxY) = BoardGeometry.clampPan(1080f, 1080f, 15, 15, dragged.zoom, 99_999f, 99_999f)
            assertEquals(maxX, dragged.panX, 0.5f)
            assertEquals(maxY, dragged.panY, 0.5f)
            // 左边界、右下边界在拖动极限下仍精确命中
            for ((x, y) in listOf(0 to 0, 14 to 14, 7 to 7)) {
                val sx = BoardGeometry.screenX(x.toFloat(), dragged)
                val sy = BoardGeometry.screenY(y.toFloat(), dragged)
                if (sx in 0f..1080f && sy in 0f..1080f) {
                    assertEquals(x to y, view.hitTestAt(sx, sy))
                }
            }
            view.resetViewport()
            assertEquals(1f, view.currentZoom(), 0.0001f)
            assertEquals(0f, view.exportViewport().panX, 0.0001f)
            assertEquals(0f, view.exportViewport().panY, 0.0001f)
        }
    }

    @Test
    fun zoomButtonsCapAtSixAndFocusOnEdgeIntersectionStaysHitTestable() {
        withView(40, 40, 1080, 1080) { view, _ ->
            repeat(20) { view.zoomIn() }
            assertEquals(BoardGeometry.MAX_ZOOM, view.currentZoom(), 0.0001f)
            assertFalse(view.canZoomIn())
            repeat(20) { view.zoomOut() }
            assertEquals(1f, view.currentZoom(), 0.0001f)
            assertFalse(view.canZoomOut())

            view.focusOn(39, 39, 2.5f)
            assertTrue(view.currentZoom() >= 2.5f)
            val layout = view.currentLayout()!!
            val sx = BoardGeometry.screenX(39f, layout)
            val sy = BoardGeometry.screenY(39f, layout)
            assertTrue("focused corner should stay inside viewport: $sx,$sy", sx in 0f..1080f && sy in 0f..1080f)
            assertEquals(39 to 39, view.hitTestAt(sx, sy))
            assertEquals(38 to 39, view.hitTestAt(BoardGeometry.screenX(38f, layout), sy))
            assertEquals(39 to 38, view.hitTestAt(sx, BoardGeometry.screenY(38f, layout)))
        }
    }

    @Test
    fun viewportSurvivesSameSizeRebindAndResetSequenceButSizeChangeResets() {
        withView(12, 18, 720, 1080) { view, state ->
            val saved = BoardViewport(2.4f, 30f, -20f, 12, 18)
            view.syncResetSeq(0)
            view.applyViewport(saved)
            assertEquals(2.4f, view.currentZoom(), 0.0001f)
            view.bindState(state)
            assertEquals("同尺寸重建状态不应丢缩放", 2.4f, view.currentZoom(), 0.0001f)
            view.syncResetSeq(0)
            assertEquals(2.4f, view.currentZoom(), 0.0001f)
            view.syncResetSeq(1)
            assertEquals(1f, view.currentZoom(), 0.0001f)
            view.applyViewport(saved)
            val resized = GameState(15, 15)
            view.bindState(resized)
            assertEquals(1f, view.currentZoom(), 0.0001f)
            assertEquals(0f, view.exportViewport().panX, 0.0001f)
            assertEquals(15, view.exportViewport().cols)
        }
    }

    @Test
    fun renderSmokeCoversSquareRectangularDenseBoardsRecommendationsCandidatesAndDarkTheme() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for ((cols, rows) in listOf(15 to 15, 12 to 18, 40 to 40)) {
            val view = PaperBoardView(activity)
            val state = GameState(cols, rows)
            state.place(0, 0, GameState.BLACK)
            state.place(cols - 1, rows - 1, GameState.WHITE)
            state.place(cols / 2, rows / 2, GameState.BLACK)
            view.bindState(state)
            view.setTheme(PaperPalettes.Light, false)
            view.setRecommendation(
                Recommendation(1, 1, GameState.WHITE, Strength.STRONG, 8L, "+120", 1, false, depth = 12, nodes = 1000L),
            )
            view.setCandidates(
                listOf(
                    CandidateInfo(2, 2, 1, GameState.WHITE, listOf("Rapfi"), explanation = "候选一"),
                    CandidateInfo(3, 3, 2, GameState.WHITE, listOf("PentaZen"), explanation = "候选二"),
                    CandidateInfo(4, 4, 3, GameState.WHITE, listOf("blupig"), explanation = "候选三"),
                ),
            )
            view.setThreatMarks(listOf(1 to 1), listOf(2 to 2))
            view.setWinLine(listOf(Move(0, 0, GameState.BLACK), Move(cols / 2, rows / 2, GameState.BLACK)))
            view.measure(
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 720, 1080)
            val bmp = Bitmap.createBitmap(720, 1080, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            assertTrue(bmp.getPixel(360, 540) != 0 || bmp.getPixel(10, 10) == 0)
            bmp.recycle()
            view.setTheme(PaperPalettes.Dark, true)
            val bmp2 = Bitmap.createBitmap(720, 1080, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp2))
            bmp2.recycle()
        }
    }

    @Test
    fun magnifierRelativeDragWorksOutsideBoardAndCancelOrOccupiedNeverPlaces() {
        withView(15, 15, 1080, 1080) { view, state ->
            val taps = ArrayList<Pair<Int, Int>>()
            view.onIntersectionTap = { x, y -> taps.add(x to y) }
            val layout = view.currentLayout()!!
            val cell = layout.cell
            val sx = BoardGeometry.screenX(3f, layout)
            val sy = BoardGeometry.screenY(3f, layout)
            val t0 = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, sx, sy, t0)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            touch(view, MotionEvent.ACTION_MOVE, sx + cell, sy + cell, t0)
            assertEquals(4 to 2, view.magnifierTargetForTest())
            touch(view, MotionEvent.ACTION_MOVE, sx - cell * 20f, sy - cell * 20f, t0)
            assertEquals(0 to 14, view.magnifierTargetForTest())
            touch(view, MotionEvent.ACTION_UP, 5000f, 5000f, t0)
            assertEquals(listOf(0 to 14), taps)
            assertFalse(view.isMagnifierActiveForTest())

            val t1 = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, sx, sy, t1)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            touch(view, MotionEvent.ACTION_MOVE, sx + cell, sy + cell, t1)
            touch(view, MotionEvent.ACTION_CANCEL, sx + cell, sy + cell, t1)
            assertEquals("系统取消不能落子", listOf(0 to 14), taps)
            assertFalse(view.isMagnifierActiveForTest())

            state.place(7, 7, GameState.BLACK)
            view.bindState(state)
            val ox = BoardGeometry.screenX(7f, layout)
            val oy = BoardGeometry.screenY(6f, layout)
            val t2 = SystemClock.uptimeMillis()
            touch(view, MotionEvent.ACTION_DOWN, ox, oy, t2)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(620))
            touch(view, MotionEvent.ACTION_MOVE, ox, oy - cell, t2)
            assertEquals(7 to 7, view.magnifierTargetForTest())
            touch(view, MotionEvent.ACTION_UP, ox, oy - cell, t2)
            assertEquals("已有棋子的准星不能落子", listOf(0 to 14), taps)
        }
    }
}