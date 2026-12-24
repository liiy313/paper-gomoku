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
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.GameState
import com.papergomoku.ui.BoardView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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

/**
 * 界面 + 真实 Rapfi 引擎端到端测试：全自动执黑开局、录入对方白棋后自动应手、切执白自动应手、12×18 自定义棋盘。
 * 需要环境变量 RAPFI_TEST_BINARY 指向宿主 x64 Rapfi 或 qemu-aarch64 包装脚本。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class EngineUiTest {

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitFor(activity: MainActivity, timeoutMs: Long = 40_000, message: String = "等待界面结果超时", condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(40)
        }
        throw AssertionError("$message，当前 tvResult=${activity.findViewById<TextView>(R.id.tvResult).text}")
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

    private fun tapCell(board: BoardView, x: Int, y: Int, cols: Int, rows: Int) {
        val cell = readFloat(board, "baseCell") * readFloat(board, "zoom")
        val panX = readFloat(board, "panX")
        val panY = readFloat(board, "panY")
        val centerX = ((cols - 1) + 2.5f) / 2f
        val centerY = ((rows - 1) + 2.5f) / 2f
        val sx = board.width / 2f + panX + (1.25f + x - centerX) * cell
        val sy = board.height / 2f + panY - (1.25f + y - centerY) * cell
        assertTrue("点击坐标 ($sx,$sy) 应在棋盘内", sx in 1f..(board.width - 1f) && sy in 1f..(board.height - 1f))
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, sx, sy, 0)
        val up = MotionEvent.obtain(now, now + 40L, MotionEvent.ACTION_UP, sx, sy, 0)
        board.dispatchTouchEvent(down)
        board.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun latestDialog(): AlertDialog {
        idle()
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    private fun firstEmptyNear(state: GameState, px: Int, py: Int): Pair<Int, Int> {
        for (r in 0..maxOf(state.cols, state.rows)) {
            for (y in 0 until state.rows) {
                for (x in 0 until state.cols) {
                    if (kotlin.math.abs(x - px) + kotlin.math.abs(y - py) == r && state.stoneAt(x, y) == GameState.EMPTY) return x to y
                }
            }
        }
        throw IllegalStateException("没有空位")
    }

    @Test
    fun fullyAutomaticFlowWithRealRapfiForBlackWhiteAnd12x18() {
        val raw = System.getProperty("rapfi.test.binary") ?: System.getenv("RAPFI_TEST_BINARY")
        val binary = raw?.let { File(it) }?.takeIf { it.isFile && it.canExecute() }
        assumeTrue("未提供可执行的 RAPFI_TEST_BINARY，跳过界面+引擎端到端测试", binary != null)

        val app = RuntimeEnvironment.getApplication()
        EngineAssets.testReadyOverride = null
        EngineAssets.installBundledFallback(app)
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()

        val originalFactory = MainActivity.engineFactory
        MainActivity.engineFactory = { ctx -> RapfiEngine(ctx, binaryOverride = binary, engineDirOverride = EngineAssets.engineDir(ctx)) }
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            idle()
            val board = activity.findViewById<BoardView>(R.id.boardView)
            val result = activity.findViewById<TextView>(R.id.tvResult)
            val summary = activity.findViewById<TextView>(R.id.tvGameSummary)
            val sizeLabel = activity.findViewById<TextView>(R.id.tvBoardSize)
            assertTrue(activity.findViewById<TextView>(R.id.tvEngineStatus).text.toString().contains("引擎就绪"))

            // 选强度「简单」，避免真引擎用例等待过久；此时执边对话框仍在
            activity.findViewById<MaterialButtonToggleGroup>(R.id.toggleStrength).check(R.id.btnStrengthEasy)
            idle()
            val side = latestDialog()
            assertNotNull("打开应用应先弹执黑/执白选择", side.findViewById<View>(R.id.btnChooseBlack))

            // ① 执黑（先手）：无需任何点击，AI 用真实 Rapfi 自动给出并落下第一手
            side.findViewById<View>(R.id.btnChooseBlack)!!.performClick()
            idle()
            waitFor(activity, message = "真实 Rapfi 应自动落下黑棋开局") {
                boardState(board).history.size == 1 && result.text.toString().startsWith("推荐：黑棋")
            }
            val state = boardState(board)
            assertEquals(GameState.BLACK, state.history[0].color)
            val opening = boardRecommendation(board)
            assertNotNull(opening)
            assertEquals(GameState.BLACK, opening!!.color)
            assertEquals(opening.x, state.history[0].x)
            assertEquals(opening.y, state.history[0].y)
            assertTrue(opening.x in 0 until 15 && opening.y in 0 until 15)
            assertTrue("真实引擎应标注整盘分析：${result.text}", result.text.toString().contains("Rapfi 整盘精确分析"))
            assertTrue(result.text.toString().contains("先手第一手已自动落子"))
            assertTrue(summary.text.toString().contains("AI 执黑"))
            screenshot(activity.window.decorView, "06_real_engine_black_opening_15x15.png")

            // ② 在棋盘上点一手对方白棋，真实引擎立即自动算黑棋应手并落子
            val whitePoint = firstEmptyNear(state, 7, 8)
            tapCell(board, whitePoint.first, whitePoint.second, 15, 15)
            assertEquals(GameState.WHITE, state.history.last().color)
            waitFor(activity, message = "真实 Rapfi 应在白棋录入后自动应手") {
                state.history.size == 3 && result.text.toString().startsWith("推荐：黑棋")
            }
            assertEquals(listOf(GameState.BLACK, GameState.WHITE, GameState.BLACK), state.history.map { it.color })
            val reply = boardRecommendation(board)!!
            assertEquals(GameState.BLACK, reply.color)
            assertEquals(reply.x, state.history[2].x)
            assertEquals(reply.y, state.history[2].y)
            assertTrue(reply.x in 0 until 15 && reply.y in 0 until 15)
            assertTrue(result.text.toString().contains("已自动落子；请在棋盘上录入对方白棋落子"))
            screenshot(activity.window.decorView, "07_real_engine_black_reply_15x15.png")

            // ③ 新开一局 -> 执白（后手）：空盘等待录入黑棋第一手
            activity.findViewById<View>(R.id.btnNewGame)!!.performClick()
            idle()
            val newGameDialog = latestDialog()
            newGameDialog.findViewById<View>(R.id.btnChooseWhite)!!.performClick()
            idle()
            assertTrue("执白新局应清空棋盘", state.history.isEmpty())
            assertTrue(result.text.toString().contains("请录入对方（黑棋）的第一手落子"))
            assertTrue(summary.text.toString().contains("AI 执白"))

            // 录入对方黑棋中心，真实引擎自动算白棋应手
            tapCell(board, 7, 7, 15, 15)
            assertEquals(GameState.BLACK, state.stoneAt(7, 7))
            waitFor(activity, message = "真实 Rapfi 应自动应白棋") {
                state.history.size == 2 && result.text.toString().startsWith("推荐：白棋")
            }
            assertEquals(GameState.WHITE, state.history[1].color)
            val whiteReply = boardRecommendation(board)!!
            assertEquals(GameState.WHITE, whiteReply.color)
            assertEquals(whiteReply.x, state.history[1].x)
            assertEquals(whiteReply.y, state.history[1].y)
            assertTrue(whiteReply.x in 0 until 15 && whiteReply.y in 0 until 15)
            screenshot(activity.window.decorView, "08_real_engine_white_reply_15x15.png")

            // ④ 切到 12 列 × 18 行（已有棋子需确认清空），执白继续：录入 F9 黑棋后真实引擎自动应白棋
            sizeLabel.performClick()
            idle()
            val sizeDialog = latestDialog()
            sizeDialog.findViewById<EditText>(R.id.etCols)!!.setText("12")
            sizeDialog.findViewById<EditText>(R.id.etRows)!!.setText("18")
            sizeDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            idle()
            val confirm = latestDialog()
            assertTrue(confirm !== sizeDialog)
            confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            idle()
            assertEquals("12×18 ▾", sizeLabel.text.toString())
            assertTrue(boardState(board).history.isEmpty())
            assertTrue(result.text.toString().contains("请录入对方（黑棋）的第一手落子"))

            tapCell(board, 5, 8, 12, 18)
            assertEquals(GameState.BLACK, boardState(board).stoneAt(5, 8))
            waitFor(activity, message = "12×18 上真实 Rapfi 应自动应白棋") {
                boardState(board).history.size == 2 && result.text.toString().startsWith("推荐：白棋")
            }
            val rec12 = boardRecommendation(board)!!
            assertEquals(GameState.WHITE, rec12.color)
            assertTrue("12×18 推荐必须落在有效区域内：${rec12.x},${rec12.y}", rec12.x in 0 until 12 && rec12.y in 0 until 18)
            assertEquals((rec12.x to rec12.y), boardState(board).history[1].let { it.x to it.y })
            assertTrue(result.text.toString().contains("Rapfi 整盘精确分析"))
            screenshot(activity.window.decorView, "09_real_engine_white_reply_12x18.png")

            // ⑤ 12×18 上改执黑（先手），真实引擎自动落下黑棋开局且不越界
            activity.findViewById<View>(R.id.btnNewGame)!!.performClick()
            idle()
            latestDialog().findViewById<View>(R.id.btnChooseBlack)!!.performClick()
            idle()
            waitFor(activity, message = "12×18 上真实 Rapfi 应自动落下黑棋开局") {
                boardState(board).history.size == 1 && result.text.toString().startsWith("推荐：黑棋")
            }
            val opening12 = boardRecommendation(board)!!
            assertEquals(GameState.BLACK, opening12.color)
            assertTrue("12×18 黑棋开局必须落在有效区域内：${opening12.x},${opening12.y}", opening12.x in 0 until 12 && opening12.y in 0 until 18)
            assertTrue(result.text.toString().contains("先手第一手已自动落子"))
            screenshot(activity.window.decorView, "10_real_engine_black_opening_12x18.png")

            // ⑥ 点「悔棋」：撤回开局并自动重新计算第一手（仍为合法黑棋）
            activity.findViewById<View>(R.id.btnUndo)!!.performClick()
            idle()
            waitFor(activity, message = "悔棋后应自动重算开局") {
                boardState(board).history.size == 1 && result.text.toString().startsWith("推荐：黑棋")
            }
            val recomputed = boardRecommendation(board)!!
            assertEquals(GameState.BLACK, recomputed.color)
            assertTrue(recomputed.x in 0 until 12 && recomputed.y in 0 until 18)
            assertFalse(boardState(board).history.isEmpty())
        } finally {
            MainActivity.engineFactory = originalFactory
            EngineAssets.testReadyOverride = null
        }
    }

    private fun screenshot(view: View, name: String) {
        val w = if (view.width > 0) view.width else 1080
        val h = if (view.height > 0) view.height else 2400
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val dir = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }
        FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
