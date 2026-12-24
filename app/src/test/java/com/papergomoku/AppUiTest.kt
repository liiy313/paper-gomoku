package com.papergomoku

import android.content.Context
import android.content.DialogInterface
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButtonToggleGroup
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import com.papergomoku.ui.BoardView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class AppUiTest {

    /** 确定性假引擎：不启动真实进程，只按请求返回最近中心的空位，用于快速验证全自动交互。 */
    private class FakeEngine : GomokuEngine {
        val requests = mutableListOf<AnalysisRequest>()
        override suspend fun analyze(
            request: AnalysisRequest,
            onProgress: (completed: Int, total: Int) -> Unit
        ): Recommendation {
            requests.add(request)
            onProgress(0, 1)
            onProgress(1, 1)
            val occupied = request.stones.map { it.x to it.y }.toSet()
            val cx = request.cols / 2
            val cy = request.rows / 2
            val candidates = ArrayList<Pair<Int, Int>>()
            for (y in 0 until request.rows) {
                for (x in 0 until request.cols) {
                    if ((x to y) !in occupied) candidates.add(x to y)
                }
            }
            val chosen = candidates.minWithOrNull(
                compareBy<Pair<Int, Int>>(
                    { abs(it.first - cx) + abs(it.second - cy) },
                    { it.second },
                    { it.first }
                )
            ) ?: throw IllegalStateException("棋盘已满")
            return Recommendation(
                x = chosen.first,
                y = chosen.second,
                color = request.analyzingColor,
                strength = request.strength,
                elapsedMs = 20L,
                evalText = "0",
                windowCount = 1,
                tiled = false
            )
        }
    }

    private lateinit var fakeEngine: FakeEngine

    @Before
    fun setUp() {
        EngineAssets.testReadyOverride = true
        fakeEngine = FakeEngine()
        MainActivity.engineFactory = { fakeEngine }
    }

    @After
    fun tearDown() {
        EngineAssets.testReadyOverride = null
        MainActivity.engineFactory = { RapfiEngine(it) }
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitFor(
        timeoutMs: Long = 5_000,
        message: String = "等待界面状态超时",
        debug: () -> String = { "" },
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(10)
        }
        idle()
        assertTrue("$message | ${debug()}", condition())
    }

    private fun tap(view: View, x: Float, y: Float, holdMs: Long = 40L) {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + holdMs, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun readFloat(board: BoardView, name: String): Float {
        val f = BoardView::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(board) as Float
    }

    private fun boardState(board: BoardView): GameState {
        val f = BoardView::class.java.getDeclaredField("state")
        f.isAccessible = true
        return f.get(board) as GameState
    }

    private fun boardRecommendation(board: BoardView): Recommendation? {
        val f = BoardView::class.java.getDeclaredField("recommendation")
        f.isAccessible = true
        return f.get(board) as? Recommendation
    }

    /** 按 BoardView 的精确几何把逻辑坐标 (x,y) 换算成屏幕坐标，验证点选准确性。 */
    private fun tapCell(board: BoardView, x: Int, y: Int, cols: Int, rows: Int) {
        val cell = readFloat(board, "baseCell") * readFloat(board, "zoom")
        val panX = readFloat(board, "panX")
        val panY = readFloat(board, "panY")
        val centerX = ((cols - 1) + 2.5f) / 2f
        val centerY = ((rows - 1) + 2.5f) / 2f
        val sx = board.width / 2f + panX + (1.25f + x - centerX) * cell
        val sy = board.height / 2f + panY - (1.25f + y - centerY) * cell
        assertTrue("点击坐标 ($sx,$sy) 应在棋盘视图内", sx in 1f..(board.width - 1f) && sy in 1f..(board.height - 1f))
        tap(board, sx, sy)
    }

    private fun latestDialog(): AlertDialog {
        idle()
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("应弹出对话框", dialog)
        return dialog as AlertDialog
    }

    private fun clickDialogButton(dialog: AlertDialog, which: Int) {
        dialog.getButton(which).performClick()
        idle()
    }

    private fun launch(): Pair<org.robolectric.android.controller.ActivityController<MainActivity>, MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        return controller to controller.get()
    }

    private fun chooseSideFromLatest(color: Int): AlertDialog {
        val dialog = latestDialog()
        assertTrue("执黑/执白对话框应显示", dialog.isShowing)
        val buttonId = if (color == GameState.BLACK) R.id.btnChooseBlack else R.id.btnChooseWhite
        val button = dialog.findViewById<View>(buttonId)!!
        assertNotNull("对话框应包含执黑/执白按钮", button)
        button.performClick()
        idle()
        return dialog
    }

    private fun assertGeometry(board: BoardView, cols: Int, rows: Int, expectedCell: Float) {
        assertEquals((cols - 1) + 2.5f, readFloat(board, "boardWidthUnits"), 0.001f)
        assertEquals((rows - 1) + 2.5f, readFloat(board, "boardHeightUnits"), 0.001f)
        assertEquals(expectedCell, readFloat(board, "baseCell"), 0.5f)
    }

    private fun screenshot(view: View, name: String) {
        val w = if (view.width > 0) view.width else 1080
        val h = if (view.height > 0) view.height else 2400
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (view.width <= 0) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, w, h)
        }
        view.draw(canvas)
        val dir = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }
        val out = File(dir, name)
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENSHOT=" + out.absolutePath + " " + w + "x" + h)
    }

    @Test
    fun openAsksSide_blackSideAutoOpeningAndAutoReplyAfterOpponentMove() {
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val result = activity.findViewById<TextView>(R.id.tvResult)
        val summary = activity.findViewById<TextView>(R.id.tvGameSummary)
        assertEquals("请选择执黑或执白开始", summary.text.toString())

        // 打开先问「这次你是执白还是黑？」
        val side = latestDialog()
        assertTrue(side.isShowing)
        assertNotNull(side.findViewById<View>(R.id.btnChooseBlack))
        assertNotNull(side.findViewById<View>(R.id.btnChooseWhite))

        // 选执黑（先手）：AI 立即自动算第一手并落子，不需要点任何推荐按钮
        side.findViewById<View>(R.id.btnChooseBlack)!!.performClick()
        idle()
        waitFor(
            message = "AI 应自动落下黑棋第一手",
            debug = { "history=${boardState(board).history.map { "${it.color}@${it.x},${it.y}" }} requests=${fakeEngine.requests.size} result=${result.text} summary=${summary.text} toast=${org.robolectric.shadows.ShadowToast.getTextOfLatestToast()}" }
        ) { boardState(board).history.size == 1 && result.text.toString().startsWith("推荐：黑棋") }
        val state = boardState(board)
        assertEquals(GameState.BLACK, state.history[0].color)
        assertEquals(1, fakeEngine.requests.size)
        assertEquals(GameState.BLACK, fakeEngine.requests[0].analyzingColor)
        assertTrue(fakeEngine.requests[0].stones.isEmpty())
        val opening = boardRecommendation(board)
        assertNotNull("棋盘应标记 AI 推荐的开局落点", opening)
        assertEquals(GameState.BLACK, opening!!.color)
        assertEquals(opening.x, state.history[0].x)
        assertEquals(opening.y, state.history[0].y)
        assertTrue("实际结果：${result.text}", result.text.toString().startsWith("推荐：黑棋 ${opening.coord}（第 ${opening.x + 1} 列，第 ${opening.y + 1} 行）"))
        assertTrue("实际结果：${result.text}", result.text.toString().contains("先手第一手已自动落子"))
        assertTrue(result.text.toString().contains("Rapfi 整盘精确分析"))
        assertTrue(summary.text.toString().contains("第 1 手"))
        assertTrue(summary.text.toString().contains("AI 执黑"))
        screenshot(activity.window.decorView, "01_auto_black_opening_15x15.png")

        // 用户只录入对方白棋位置：点棋盘后 AI 自动应手（黑棋落子），不需要切黑白/点推荐
        tapCell(board, 7, 8, 15, 15)
        waitFor(
            message = "对手白棋应与 AI 黑棋应手先后落好",
            debug = { "history=${state.history.map { "${it.color}@${it.x},${it.y}" }} requests=${fakeEngine.requests.size} result=${result.text} summary=${summary.text} toast=${org.robolectric.shadows.ShadowToast.getTextOfLatestToast()}" }
        ) { state.history.size == 3 && fakeEngine.requests.size == 2 && result.text.toString().startsWith("推荐：黑棋") }
        assertEquals("第 2 手应为对手录入的白棋", GameState.WHITE, state.history[1].color)
        assertEquals(listOf(GameState.BLACK, GameState.WHITE, GameState.BLACK), state.history.map { it.color })
        val second = fakeEngine.requests[1]
        assertEquals(GameState.BLACK, second.analyzingColor)
        assertEquals(2, second.stones.size)
        val reply = boardRecommendation(board)
        assertNotNull(reply)
        assertEquals(GameState.BLACK, reply!!.color)
        assertEquals(reply.x, state.history[2].x)
        assertEquals(reply.y, state.history[2].y)
        assertTrue(result.text.toString().contains("已自动落子；请在棋盘上录入对方白棋落子"))
        assertTrue(summary.text.toString().contains("请录入对方（白棋）"))
        screenshot(activity.window.decorView, "02_auto_black_after_white_15x15.png")

        // 点已有棋子的位置不会覆盖或误录
        val before = state.history.toList()
        tapCell(board, reply.x, reply.y, 15, 15)
        idle()
        assertEquals(before, state.history)

        // 切强度只影响下一手：切「简单」后录入下一手白棋，自动应手请求应为 EASY
        activity.findViewById<MaterialButtonToggleGroup>(R.id.toggleStrength).check(R.id.btnStrengthEasy)
        idle()
        assertEquals(Strength.EASY, state.strength)
        val whiteMove = firstEmptyNear(state, 4, 4)
        tapCell(board, whiteMove.first, whiteMove.second, 15, 15)
        waitFor(message = "切换强度后 AI 应自动应手") { state.history.size == 5 && fakeEngine.requests.size == 3 && result.text.toString().contains("简单") }
        assertEquals(Strength.EASY, fakeEngine.requests[2].strength)
        assertEquals(Strength.EASY, boardRecommendation(board)!!.strength)
        assertTrue(result.text.toString().contains("简单"))
    }

    private fun firstEmptyNear(state: GameState, px: Int, py: Int): Pair<Int, Int> {
        for (r in 0..maxOf(state.cols, state.rows)) {
            for (y in 0 until state.rows) {
                for (x in 0 until state.cols) {
                    if (abs(x - px) + abs(y - py) == r && state.stoneAt(x, y) == GameState.EMPTY) return x to y
                }
            }
        }
        throw IllegalStateException("没有空位")
    }

    @Test
    fun chooseWhiteWaitsForOpponentBlackThenAutoReplies() {
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val result = activity.findViewById<TextView>(R.id.tvResult)
        val summary = activity.findViewById<TextView>(R.id.tvGameSummary)

        chooseSideFromLatest(GameState.WHITE)
        val state = boardState(board)
        assertTrue("执白后应等待对方黑棋第一手，不应自动落子", state.history.isEmpty())
        assertTrue(fakeEngine.requests.isEmpty())
        assertTrue(result.text.toString().contains("请录入对方（黑棋）的第一手落子"))
        assertTrue(summary.text.toString().contains("AI 执白"))

        // 录入对方黑棋中心点
        tapCell(board, 7, 7, 15, 15)
        assertEquals(GameState.BLACK, state.stoneAt(7, 7))
        waitFor(message = "白棋应自动应手") { state.history.size == 2 && fakeEngine.requests.size == 1 && result.text.toString().startsWith("推荐：白棋") }
        assertEquals(listOf(GameState.BLACK, GameState.WHITE), state.history.map { it.color })
        assertEquals(GameState.WHITE, fakeEngine.requests[0].analyzingColor)
        val reply = boardRecommendation(board)!!
        assertEquals(GameState.WHITE, reply.color)
        assertEquals((7 to 7), state.history[0].let { it.x to it.y })
        assertEquals((reply.x to reply.y), state.history[1].let { it.x to it.y })
        assertTrue(result.text.toString().startsWith("推荐：白棋 ${reply.coord}"))
        assertTrue(result.text.toString().contains("已自动落子；请在棋盘上录入对方黑棋落子"))
        assertTrue(summary.text.toString().contains("请录入对方（黑棋）"))
        screenshot(activity.window.decorView, "03_auto_white_reply_15x15.png")
    }

    @Test
    fun undoRevertsWholeRoundAndRecomputesOpening() {
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val result = activity.findViewById<TextView>(R.id.tvResult)
        chooseSideFromLatest(GameState.BLACK)
        val state = boardState(board)
        waitFor { state.history.size == 1 && fakeEngine.requests.size == 1 }
        val opening = state.history[0].let { it.x to it.y }

        // 录入白棋，AI 自动回黑棋
        val whitePoint = firstEmptyNear(state, 4, 4)
        tapCell(board, whitePoint.first, whitePoint.second, 15, 15)
        waitFor { state.history.size == 3 && fakeEngine.requests.size == 2 }
        assertEquals(GameState.WHITE, state.history[1].color)
        assertEquals(GameState.BLACK, state.history[2].color)

        // 第一次悔棋：撤回最近一轮（白棋 + AI 黑棋应手），回到只有开局黑棋
        activity.findViewById<View>(R.id.btnUndo)!!.performClick()
        idle()
        waitFor { state.history.size == 1 }
        assertEquals(GameState.BLACK, state.history[0].color)
        assertEquals(GameState.EMPTY, state.stoneAt(whitePoint.first, whitePoint.second))
        assertEquals((opening), state.history[0].let { it.x to it.y })
        assertEquals("悔棋后不应自动重算应手", 2, fakeEngine.requests.size)
        assertTrue(result.text.toString().contains("请录入对方（白棋）"))

        // 第二次悔棋：撤回黑棋开局第一手，由于 AI 执黑先手，应自动重算并重新落第一手
        activity.findViewById<View>(R.id.btnUndo)!!.performClick()
        idle()
        waitFor(message = "撤回开局后应自动重算第一手") { state.history.size == 1 && fakeEngine.requests.size == 3 && result.text.toString().contains("先手第一手已自动落子") }
        assertEquals(GameState.BLACK, state.history[0].color)
        assertTrue("实际结果：${result.text}", result.text.toString().contains("先手第一手已自动落子"))

        // 空盘悔棋只提示，不崩溃
        activity.findViewById<View>(R.id.btnNewGame)!!.performClick()
        idle()
        chooseSideFromLatest(GameState.WHITE)
        idle()
        activity.findViewById<View>(R.id.btnUndo)!!.performClick()
        idle()
        assertTrue(boardState(board).history.isEmpty())
    }

    @Test
    fun newGameDialogSwitchesSideAndCancelKeepsBoard() {
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val result = activity.findViewById<TextView>(R.id.tvResult)
        chooseSideFromLatest(GameState.BLACK)
        val state = boardState(board)
        waitFor { state.history.size == 1 }

        // 新开一局 -> 取消：保留当前棋局
        activity.findViewById<View>(R.id.btnNewGame)!!.performClick()
        idle()
        val dialog = latestDialog()
        assertTrue(dialog.isShowing)
        clickDialogButton(dialog, DialogInterface.BUTTON_NEGATIVE)
        assertFalse(dialog.isShowing)
        assertEquals(1, state.history.size)

        // 新开一局 -> 选执白：清空并进入等待黑棋第一手
        val requestsBeforeNewGame = fakeEngine.requests.size
        activity.findViewById<View>(R.id.btnNewGame)!!.performClick()
        idle()
        val dialog2 = latestDialog()
        dialog2.findViewById<View>(R.id.btnChooseWhite)!!.performClick()
        idle()
        assertTrue(boardState(board).history.isEmpty())
        assertTrue(result.text.toString().contains("请录入对方（黑棋）的第一手落子"))
        assertEquals(requestsBeforeNewGame, fakeEngine.requests.size)
    }

    @Test
    fun zoomPanAndDragKeepAccurateMappingWithAutoFlow() {
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        chooseSideFromLatest(GameState.WHITE)
        idle()
        val state = boardState(board)

        activity.findViewById<View>(R.id.btnZoomIn)!!.performClick()
        activity.findViewById<View>(R.id.btnZoomIn)!!.performClick()
        val zoom = readFloat(board, "zoom")
        assertTrue("应放大到 1.5 倍以上，实际 $zoom", zoom > 1.5f)

        val now = SystemClock.uptimeMillis()
        val x = board.width / 2f
        val y = board.height / 2f
        val d0 = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val d1 = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_MOVE, x - 50f, y + 10f, 0)
        val d2 = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_MOVE, x - 100f, y + 20f, 0)
        val d3 = MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP, x - 100f, y + 20f, 0)
        board.dispatchTouchEvent(d0); board.dispatchTouchEvent(d1); board.dispatchTouchEvent(d2); board.dispatchTouchEvent(d3)
        d0.recycle(); d1.recycle(); d2.recycle(); d3.recycle()
        val panX = readFloat(board, "panX")
        val panY = readFloat(board, "panY")
        assertTrue("拖动后应平移，panX=$panX panY=$panY", panX < -10f && panY > 5f)
        assertTrue("拖动不应录入棋子", state.history.isEmpty())

        // 缩放+平移后按实际几何点 (8,8)，然后再放大时仍能精确录入到指定位置
        val target = 8 to 8
        tapCell(board, target.first, target.second, 15, 15)
        assertEquals("缩放平移后点击应准确落在 H9", GameState.BLACK, state.stoneAt(target.first, target.second))
        waitFor(message = "白棋 AI 应自动应手") { state.history.size == 2 && fakeEngine.requests.size == 1 }
        assertEquals(GameState.WHITE, state.history[1].color)
        assertTrue(board.height > 100 && board.width > 100)

        activity.findViewById<View>(R.id.btnZoomReset)!!.performClick()
        assertEquals(1f, readFloat(board, "zoom"), 0.001f)
        assertEquals(0f, readFloat(board, "panX"), 0.001f)
        assertEquals(0f, readFloat(board, "panY"), 0.001f)
    }

    @Test
    fun customSizesPresetAndResizeFlowKeepGeometryAndConfirmation() {
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val sizeLabel = activity.findViewById<TextView>(R.id.tvBoardSize)
        val result = activity.findViewById<TextView>(R.id.tvResult)
        chooseSideFromLatest(GameState.WHITE)
        idle()

        val presets = listOf(
            R.id.chip10 to 10,
            R.id.chip12 to 12,
            R.id.chip15 to 15,
            R.id.chip20 to 20,
            R.id.chip25 to 25,
            R.id.chip30 to 30
        )
        for ((chipId, n) in presets) {
            sizeLabel.performClick()
            idle()
            val dialog = latestDialog()
            dialog.findViewById<View>(chipId)!!.performClick()
            assertEquals(n.toString(), dialog.findViewById<EditText>(R.id.etCols)!!.text.toString())
            assertEquals(n.toString(), dialog.findViewById<EditText>(R.id.etRows)!!.text.toString())
            clickDialogButton(dialog, DialogInterface.BUTTON_POSITIVE)
            assertEquals("$n×$n ▾", sizeLabel.text.toString())
            board.draw(Canvas(Bitmap.createBitmap(board.width.coerceAtLeast(1), board.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)))
        }

        // 手动输入 5 列 × 40 行（非正方形、极端比例）；空盘切换无需确认
        sizeLabel.performClick()
        idle()
        val d5x40 = latestDialog()
        d5x40.findViewById<EditText>(R.id.etCols)!!.setText("5")
        d5x40.findViewById<EditText>(R.id.etRows)!!.setText("40")
        clickDialogButton(d5x40, DialogInterface.BUTTON_POSITIVE)
        assertEquals("5×40 ▾", sizeLabel.text.toString())
        assertTrue(result.text.toString().contains("请录入对方（黑棋）的第一手落子"))
        screenshot(activity.window.decorView, "04_board_5x40_auto_white.png")

        // 改为 12 列 × 18 行，验证几何重算、格子等比、沿边落点准确、AI 推荐不越界
        sizeLabel.performClick()
        idle()
        val d12 = latestDialog()
        d12.findViewById<EditText>(R.id.etCols)!!.setText("12")
        d12.findViewById<EditText>(R.id.etRows)!!.setText("18")
        clickDialogButton(d12, DialogInterface.BUTTON_POSITIVE)
        assertEquals("12×18 ▾", sizeLabel.text.toString())
        val cell12x18 = min(board.width / (12f + 1.5f), board.height / (18f + 1.5f)) * 0.96f
        assertGeometry(board, 12, 18, cell12x18)

        // 点击 12×18 上的 F9 (5,8)：白棋一方自动应手，推荐必须在 0..11 / 0..17 内
        val state = boardState(board)
        tapCell(board, 5, 8, 12, 18)
        assertEquals("12×18 上 F9 应为黑棋", GameState.BLACK, state.stoneAt(5, 8))
        waitFor(
            message = "12×18 上白棋应自动应手",
            debug = { "history=${state.history.map { "${it.color}@${it.x},${it.y}" }} requests=${fakeEngine.requests.size} result=${result.text} summary=${activity.findViewById<TextView>(R.id.tvGameSummary).text} toast=${org.robolectric.shadows.ShadowToast.getTextOfLatestToast()}" }
        ) { state.history.size == 2 && fakeEngine.requests.size == 1 && result.text.toString().startsWith("推荐：白棋") }
        val reply = boardRecommendation(board)!!
        assertEquals(GameState.WHITE, reply.color)
        assertTrue("12×18 推荐坐标不能越界：${reply.x},${reply.y}", reply.x in 0 until 12 && reply.y in 0 until 18)
        assertEquals((reply.x to reply.y), state.history[1].let { it.x to it.y })
        assertEquals(12, fakeEngine.requests[0].cols)
        assertEquals(18, fakeEngine.requests[0].rows)
        screenshot(activity.window.decorView, "05_board_12x18_auto_white.png")

        // 已有棋子时改尺寸必须先确认清空；取消则不变
        sizeLabel.performClick()
        idle()
        val dBack = latestDialog()
        dBack.findViewById<EditText>(R.id.etCols)!!.setText("15")
        dBack.findViewById<EditText>(R.id.etRows)!!.setText("15")
        clickDialogButton(dBack, DialogInterface.BUTTON_POSITIVE)
        val confirm = latestDialog()
        assertTrue(confirm !== dBack)
        clickDialogButton(confirm, DialogInterface.BUTTON_NEGATIVE)
        assertEquals("12×18 ▾", sizeLabel.text.toString())
        assertEquals(2, state.history.size)

        // 再次改回 15×15 并确认清空，几何重算为 15×15
        sizeLabel.performClick()
        idle()
        val dBack2 = latestDialog()
        dBack2.findViewById<EditText>(R.id.etCols)!!.setText("15")
        dBack2.findViewById<EditText>(R.id.etRows)!!.setText("15")
        clickDialogButton(dBack2, DialogInterface.BUTTON_POSITIVE)
        val confirm2 = latestDialog()
        clickDialogButton(confirm2, DialogInterface.BUTTON_POSITIVE)
        assertEquals("15×15 ▾", sizeLabel.text.toString())
        assertTrue(boardState(board).history.isEmpty())
        val cell15 = min(board.width / (15f + 1.5f), board.height / (15f + 1.5f)) * 0.96f
        assertGeometry(board, 15, 15, cell15)

        // 非法尺寸 41 被拒绝且对话框不关闭
        sizeLabel.performClick()
        idle()
        val badDialog = latestDialog()
        badDialog.findViewById<EditText>(R.id.etCols)!!.setText("41")
        badDialog.findViewById<EditText>(R.id.etRows)!!.setText("18")
        badDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals("15×15 ▾", sizeLabel.text.toString())
        assertEquals(View.VISIBLE, badDialog.findViewById<View>(R.id.tvSizeError)!!.visibility)
        assertTrue(badDialog.isShowing)
        badDialog.dismiss()
    }

    @Test
    fun firstLaunchShowsEnginePromptAndLaterRetriesAutomatically() {
        EngineAssets.testReadyOverride = false
        val (_, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val result = activity.findViewById<TextView>(R.id.tvResult)

        val side = latestDialog()
        assertTrue(side.isShowing)
        assertNotNull("首次打开先问执黑/执白", side.findViewById<View>(R.id.btnChooseBlack))
        side.findViewById<View>(R.id.btnChooseBlack)!!.performClick()
        idle()

        val prompt = latestDialog()
        assertTrue("选完执黑且资源未就绪应弹出下载提示", prompt.isShowing)
        assertTrue(prompt !== side)
        assertTrue(prompt.findViewById<TextView>(android.R.id.message)?.text?.toString().orEmpty().contains("首次使用需要下载"))
        clickDialogButton(prompt, DialogInterface.BUTTON_NEGATIVE)
        assertFalse(prompt.isShowing)
        assertTrue("取消下载后不应自动落子", boardState(board).history.isEmpty())
        assertTrue(result.text.toString().contains("需要下载 Rapfi 引擎资源"))

        // 模拟资源就绪后，点棋盘即自动重试并落下开局黑棋
        EngineAssets.testReadyOverride = true
        tapCell(board, 7, 7, 15, 15)
        waitFor(
            message = "资源就绪后点击棋盘应重试并自动落子",
            debug = { "history=${boardState(board).history.map { "${it.color}@${it.x},${it.y}" }} requests=${fakeEngine.requests.size} result=${result.text} toast=${org.robolectric.shadows.ShadowToast.getTextOfLatestToast()}" }
        ) { boardState(board).history.size == 1 && result.text.toString().startsWith("推荐：黑棋") }
        assertEquals(GameState.BLACK, boardState(board).history[0].color)
        assertTrue("实际结果：${result.text}", result.text.toString().startsWith("推荐：黑棋"))
    }

    @Test
    fun savedGameRestoresWithoutAskingSideAgain() {
        val (controller, activity) = launch()
        val board = activity.findViewById<BoardView>(R.id.boardView)
        val result = activity.findViewById<TextView>(R.id.tvResult)
        val summary = activity.findViewById<TextView>(R.id.tvGameSummary)
        chooseSideFromLatest(GameState.WHITE)
        idle()
        tapCell(board, 5, 5, 15, 15)
        val state = boardState(board)
        waitFor { state.history.size == 2 && fakeEngine.requests.size == 1 }
        val before = state.history.toList()
        assertEquals(1, fakeEngine.requests.size)

        controller.pause().stop().destroy()

        val restarted = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        val board2 = restarted.findViewById<BoardView>(R.id.boardView)
        val result2 = restarted.findViewById<TextView>(R.id.tvResult)
        val summary2 = restarted.findViewById<TextView>(R.id.tvGameSummary)
        assertEquals(before, boardState(board2).history.toList())
        assertTrue("恢复已有棋局后应继续等待对方黑棋，而不是重新弹出选边", result2.text.toString().contains("请录入对方（黑棋）在纸上的落子位置"))
        assertTrue(summary2.text.toString().contains("第 2 手"))
        assertTrue(summary2.text.toString().contains("AI 执白"))
        assertEquals("恢复棋局不应重复触发 AI 分析", 1, fakeEngine.requests.size)
        // 继续录入下一手黑棋 -> 仍自动应手
        val nextWhite = firstEmptyNear(boardState(board2), 2, 2)
        tapCell(board2, nextWhite.first, nextWhite.second, 15, 15)
        waitFor { boardState(board2).history.size == 4 && fakeEngine.requests.size == 2 }
        assertEquals(GameState.WHITE, boardState(board2).history[3].color)
    }
}
