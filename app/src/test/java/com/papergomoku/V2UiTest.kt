package com.papergomoku

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.Recommendation
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemSnapshot
import com.papergomoku.ui.AnalysisActivity
import com.papergomoku.ui.BoardView
import com.papergomoku.ui.CoachActivity
import com.papergomoku.ui.ManagerActivity
import com.papergomoku.ui.ReviewActivity
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V2UiTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val healthy = SystemSnapshot(2048, 4096, false, 30.0, 80, false, false, 8)
    private lateinit var fakePrimary: ScriptEngine

    private class ScriptEngine(private val plan: (AnalysisRequest) -> Recommendation) : GomokuEngine {
        val requests = mutableListOf<AnalysisRequest>()
        override suspend fun analyze(request: AnalysisRequest, onProgress: (Int, Int) -> Unit): Recommendation {
            requests.add(request)
            onProgress(0, 1); onProgress(1, 1)
            return plan(request)
        }
    }

    private fun rec(x: Int, y: Int, color: Int, eval: Double = 150.0, text: String = "150", depth: Int = 15, nodes: Long = 12345L, speed: Long = 20000L) =
        Recommendation(x, y, color, Strength.STRONGEST, 15L, text, 1, false, evalScore = eval, depth = depth, nodes = nodes, speed = speed)

    @Before
    fun setUp() {
        EngineAssets.testReadyOverride = true
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        ProSettings(app).clearAll()
        ProStore.boardSnapshot = null; ProStore.result = null; ProStore.liveReview = null; ProStore.liveReviewLabel = ""
        ProStore.coach = null; ProStore.review = null; ProStore.pendingFocus = null
        fakePrimary = ScriptEngine { req ->
            val empty = req.stones.map { it.x to it.y }.toSet()
            val choices = listOf(6 to 6, 9 to 7, 6 to 8, 8 to 6, 5 to 5, 10 to 9)
            val pick = choices.firstOrNull { it !in empty && it !in req.banned } ?: (0 to 0)
            rec(pick.first, pick.second, req.analyzingColor)
        }
        MainActivity.engineFactory = { ScriptEngine { req ->
            val empty = req.stones.map { it.x to it.y }.toSet()
            val pick = listOf(7 to 8, 8 to 7, 6 to 7, 7 to 6, 9 to 9).firstOrNull { it !in empty } ?: (0 to 0)
            rec(pick.first, pick.second, req.analyzingColor, eval = 20.0, text = "20", depth = 8, nodes = 1200)
        } }
        MainActivity.orchestratorFactory = { ctx ->
            ProAnalysisOrchestrator(
                ctx, fakePrimary, emptyList(),
                modelManager = ModelDownloadManager(ctx),
                settings = ProSettings(ctx).apply { autoResourceMode = true },
                snapshotProvider = { healthy }
            )
        }
    }

    @After
    fun tearDown() {
        EngineAssets.testReadyOverride = null
        MainActivity.engineFactory = { RapfiEngine(it) }
        MainActivity.orchestratorFactory = { ProAnalysisOrchestrator.create(it) }
        ProStore.boardSnapshot = null; ProStore.result = null; ProStore.liveReview = null; ProStore.liveReviewLabel = ""
        ProStore.coach = null; ProStore.review = null; ProStore.pendingFocus = null
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun waitFor(timeoutMs: Long = 6_000, message: String = "等待超时", condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(10)
        }
        idle()
        assertTrue(message, condition())
    }

    private fun readFloat(board: BoardView, name: String): Float {
        val f = BoardView::class.java.getDeclaredField(name); f.isAccessible = true
        return f.get(board) as Float
    }

    private fun boardState(board: BoardView): GameState {
        val f = BoardView::class.java.getDeclaredField("state"); f.isAccessible = true
        return f.get(board) as GameState
    }

    private fun boardRecommendation(board: BoardView): Recommendation? {
        val f = BoardView::class.java.getDeclaredField("recommendation"); f.isAccessible = true
        return f.get(board) as? Recommendation
    }

    @Suppress("UNCHECKED_CAST")
    private fun boardCandidates(board: BoardView): List<Any> {
        val f = BoardView::class.java.getDeclaredField("candidates"); f.isAccessible = true
        return f.get(board) as List<Any>
    }

    private fun tap(board: BoardView, x: Float, y: Float, holdMs: Long = 40L) {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + holdMs, MotionEvent.ACTION_UP, x, y, 0)
        board.dispatchTouchEvent(down); board.dispatchTouchEvent(up)
        down.recycle(); up.recycle()
    }

    private fun tapCell(board: BoardView, x: Int, y: Int, cols: Int, rows: Int) {
        val cell = readFloat(board, "baseCell") * readFloat(board, "zoom")
        val panX = readFloat(board, "panX")
        val panY = readFloat(board, "panY")
        val centerX = ((cols - 1) + 2.5f) / 2f
        val centerY = ((rows - 1) + 2.5f) / 2f
        val sx = board.width / 2f + panX + (1.25f + x - centerX) * cell
        val sy = board.height / 2f + panY - (1.25f + y - centerY) * cell
        assertTrue("点击坐标应位于棋盘内 ($sx,$sy) ${board.width}x${board.height}", sx in 1f..(board.width - 1f) && sy in 1f..(board.height - 1f))
        tap(board, sx, sy)
    }

    private fun allTexts(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) out.add(v.text?.toString() ?: "")
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun hasText(root: View, needle: String): Boolean = allTexts(root).any { it.contains(needle) }

    private fun clickableWithText(root: View, needle: String): View? {
        var found: View? = null
        fun walk(v: View) {
            if (found != null) return
            if (v is TextView && v.text?.toString()?.contains(needle) == true) {
                var p: View? = v
                while (p != null) {
                    if (p.isClickable && p !is android.widget.Button) { found = p; return }
                    p = p.parent as? View
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return found
    }

    private fun screenshot(view: View, name: String) {
        val w = if (view.width > 0) view.width else 1080
        val h = if (view.height > 0) view.height else 2400
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (view.width <= 0) {
            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
        }
        view.draw(canvas)
        val dir = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }
        val out = File(dir, name)
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENSHOT=" + out.absolutePath)
    }

    private fun activeDialog(): AlertDialog {
        idle()
        val d = ShadowDialog.getLatestDialog()
        assertNotNull("应弹出对话框", d)
        return d as AlertDialog
    }

    @Test
    fun proModeFreeEntryLiveReviewAnalyzeCandidatesUndoAndSwitchBack() {
        ProSettings(app).tier = AnalysisTier.INSTANT
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        val activity = controller.get()
        // 入口对话框新增「专业分析」按钮
        val side = activeDialog()
        val proBtn = side.findViewById<View>(R.id.btnChooseProMode)
        assertNotNull("入口应提供进入专业模式按钮", proBtn)
        proBtn!!.performClick(); idle()

        val board = activity.findViewById<BoardView>(R.id.boardView)
        val proPanel = activity.findViewById<View>(R.id.proPanel)
        val autoPanel = activity.findViewById<View>(R.id.autoPanel)
        val tvProResult = activity.findViewById<TextView>(R.id.tvProResult)
        val tvProLive = activity.findViewById<TextView>(R.id.tvProLive)
        assertEquals(View.VISIBLE, proPanel.visibility)
        assertEquals(View.GONE, autoPanel.visibility)
        assertTrue(ProSettings(app).proMode)

        // 自由录入：第 1 手默认黑，自动切到白；第 2 手白，触发对手实时评价（分析方=黑）
        tapCell(board, 7, 7, 15, 15)
        waitFor(message = "第 1 手黑棋应录入") { boardState(board).history.size == 1 }
        assertEquals(GameState.BLACK, boardState(board).history[0].color)
        tapCell(board, 8, 8, 15, 15)
        waitFor(message = "第 2 手白棋应录入") { boardState(board).history.size == 2 }
        assertEquals(GameState.WHITE, boardState(board).history[1].color)
        waitFor(timeoutMs = 3_000, message = "录入白棋后应出现对手实时评价，实际：${tvProLive.text}") {
            tvProLive.text.toString().contains("第 2 手 白棋") && tvProLive.text.toString().contains("评价")
        }
        assertTrue("实时评价应引用真实引擎或棋型依据：${tvProLive.text}", tvProLive.text.contains("引擎首选") || tvProLive.text.contains("未参与"))
        assertNotNull(ProStore.liveReview)
        screenshot(activity.window.decorView, "11_v2_pro_mode_free_entry_live_review.png")

        // 切换分析方→白再切回黑
        activity.findViewById<View>(R.id.btnProWhite).performClick(); idle()
        assertTrue(activity.findViewById<TextView>(R.id.tvGameSummary).text.contains("分析白棋"))
        activity.findViewById<View>(R.id.btnProBlack).performClick(); idle()
        assertTrue(activity.findViewById<TextView>(R.id.tvGameSummary).text.contains("分析黑棋"))
        assertEquals(GameState.BLACK, boardState(board).toMove)

        // 开始分析：三候选、坐标正确、棋盘标记、推荐标记同步
        activity.findViewById<View>(R.id.btnProAnalyze).performClick()
        waitFor(timeoutMs = 5_000, message = "专业分析应完成，tvProResult=${tvProResult.text}") {
            ProStore.result != null && !ProStore.result!!.partial && tvProResult.text.toString().contains("分析完成")
        }
        val result = ProStore.result!!
        assertEquals(AnalysisTier.INSTANT, result.tier)
        assertEquals(3, result.candidates.size)
        assertEquals(listOf("G7", "J8", "G9"), result.candidates.sortedBy { it.rank }.map { it.coord })
        assertTrue(tvProResult.text.contains("首选 G7"))
        assertTrue(tvProResult.text.contains("2.J8") || tvProResult.text.contains("3.G9"))
        assertEquals(3, boardCandidates(board).size)
        val rec = boardRecommendation(board)
        assertNotNull("棋盘应标记首选推荐", rec)
        assertEquals(6, rec!!.x); assertEquals(6, rec.y)
        assertEquals(GameState.BLACK, rec.color)
        assertTrue(fakePrimary.requests.count { it.banned.isEmpty() } >= 1)
        assertTrue("备选应通过禁止前序候选生成", fakePrimary.requests.any { it.banned.isNotEmpty() })
        screenshot(activity.window.decorView, "12_v2_pro_mode_analysis_candidates.png")

        // 悔棋一手：只撤回最后 1 颗白棋并清除旧结果
        activity.findViewById<View>(R.id.btnProUndo).performClick(); idle()
        assertEquals(1, boardState(board).history.size)
        assertEquals(GameState.BLACK, boardState(board).history[0].color)
        assertEquals(null, ProStore.result)
        assertEquals(0, boardCandidates(board).size)

        // 清空棋盘（无棋时提示；有棋时确认）
        activity.findViewById<View>(R.id.btnProClear).performClick(); idle()
        val clearDialog = activeDialog()
        clearDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        assertEquals(0, boardState(board).history.size)

        // 切回全自动：空棋盘直接进入选择执黑/执白
        activity.findViewById<View>(R.id.btnModeAuto).performClick(); idle()
        val sideDialog2 = activeDialog()
        assertNotNull(sideDialog2.findViewById<View>(R.id.btnChooseBlack))
        assertFalse(ProSettings(app).proMode)
    }

    @Test
    fun analysisCoachReviewAndManagerPagesRenderRealStoreData() {
        // 构造一个包含“黑四连”和“错失成五/漏防”的棋局
        val state = GameState(15, 15)
        val history = listOf(
            Move(3, 7, GameState.BLACK), Move(10, 0, GameState.WHITE),
            Move(4, 7, GameState.BLACK), Move(11, 0, GameState.WHITE),
            Move(5, 7, GameState.BLACK), Move(10, 1, GameState.WHITE),
            Move(6, 7, GameState.BLACK), Move(11, 1, GameState.WHITE),
            Move(9, 9, GameState.BLACK)
        )
        history.forEach { state.place(it.x, it.y, it.color) }
        state.toMove = GameState.BLACK
        ProStore.updateBoard(state.copyState())
        val result = runBlocking {
            ProAnalysisOrchestrator(
                app, fakePrimary, emptyList(),
                modelManager = ModelDownloadManager(app),
                settings = ProSettings(app).apply { autoResourceMode = true },
                snapshotProvider = { healthy }
            ).analyze(state.copyState(), AnalysisTier.STANDARD)
        }
        ProStore.result = result
        ProStore.liveReview = com.papergomoku.model.MoveReview(
            8, GameState.BLACK, 9, 9, "错失胜机",
            "当时可直接成五（C8、H8），但未选择立即取胜点", engineBestCoord = "C8",
            note = "历史局面已重建：第 9 手前共 8 颗棋子；判定依据：重建局面的成五点计算"
        )
        ProStore.liveReviewLabel = "第 9 手 黑棋 J10"

        // ---- AI 战局分析页 ----
        val analysis = Robolectric.buildActivity(AnalysisActivity::class.java).setup().get()
        idle()
        val rootA = analysis.window.decorView
        assertTrue(hasText(rootA, "AI 战局分析"))
        assertTrue(hasText(rootA, "推荐候选"))
        assertTrue(hasText(rootA, "G7"))
        assertTrue(hasText(rootA, "未校准估算 · 低可信度"))
        assertTrue(hasText(rootA, "威胁识别"))
        assertTrue(hasText(rootA, "AI 战术顾问 · 危险预警"))
        assertTrue(hasText(rootA, "双方表现（逐步重建历史局面的快速统计）"))
        assertTrue(hasText(rootA, "平局概率：未单独估算"))
        assertTrue(hasText(rootA, "三引擎意见与真实指标"))
        assertTrue(hasText(rootA, "对手实时评价"))
        assertTrue(hasText(rootA, "错失胜机"))
        screenshot(rootA, "13_v2_analysis_detail_page.png")
        val candidate = clickableWithText(rootA, "#1")
        assertNotNull("候选卡片应可点击定位", candidate)
        candidate!!.performClick(); idle()
        assertEquals(6 to 6, ProStore.pendingFocus)
        assertTrue(analysis.isFinishing)

        // ---- AI 教练页（本地模型未下载 → 自动规则化讲解） ----
        ProStore.coach = null; ProStore.pendingFocus = null
        val coach = Robolectric.buildActivity(CoachActivity::class.java).setup().get()
        idle()
        waitFor(timeoutMs = 5_000, message = "教练报告应生成规则化回退") {
            hasText(coach.window.decorView, "为什么推荐") && hasText(coach.window.decorView, "规则化")
        }
        assertTrue(hasText(coach.window.decorView, "威胁"))
        screenshot(coach.window.decorView, "14_v2_coach_page.png")

        // ---- 整盘复盘页（测试中屏蔽 Rapfi 二进制 → 棋型初筛 + 诚实标注） ----
        EngineAssets.testReadyOverride = false
        ProStore.review = null
        val review = Robolectric.buildActivity(ReviewActivity::class.java).setup().get()
        idle()
        waitFor(timeoutMs = 6_000, message = "复盘应自动完成并显示总览") { hasText(review.window.decorView, "复盘总览") }
        assertTrue(hasText(review.window.decorView, "错失胜机"))
        assertTrue(hasText(review.window.decorView, "不能据此断言对手是否使用 AI"))
        assertTrue("仅棋型初筛应明确标注低可信度", hasText(review.window.decorView, "低可信度") || hasText(review.window.decorView, "仅棋型初筛"))
        screenshot(review.window.decorView, "15_v2_review_page.png")
        val moveCard = clickableWithText(review.window.decorView, "第 9 手")
        assertNotNull("复盘棋步应可点击定位", moveCard)
        moveCard!!.performClick(); idle()
        assertEquals(9 to 9, ProStore.pendingFocus)

        // ---- 引擎与模型管理页 ----
        EngineAssets.testReadyOverride = true
        val manager = Robolectric.buildActivity(ManagerActivity::class.java).setup().get()
        idle()
        val rootM = manager.window.decorView
        assertTrue(hasText(rootM, "引擎与模型管理"))
        assertTrue(hasText(rootM, "PentaZen 0.4.18"))
        assertTrue(hasText(rootM, "blupig-gomoku"))
        assertTrue(hasText(rootM, "Qwen2.5-1.5B-Instruct"))
        assertTrue(hasText(rootM, "DeepSeek-R1-Distill-Qwen-1.5B"))
        assertTrue(hasText(rootM, "MiniCPM4-0.5B-QAT"))
        assertTrue(hasText(rootM, "自动资源调度：开"))
        assertTrue(hasText(rootM, "本地语言模型实测与排名（独立于棋力引擎）"))
        assertTrue(hasText(rootM, "测试全部已就绪模型"))
        assertTrue(hasText(rootM, "固定局面 + 自对弈"))
        screenshot(rootM, "16_v2_manager_page.png")
        val autoBtn = clickableWithText(rootM, "自动资源调度：开")
        assertNotNull(autoBtn)
        autoBtn!!.performClick(); idle()
        assertFalse(ProSettings(app).autoResourceMode)
        assertTrue(hasText(manager.window.decorView, "手动资源模式"))
        assertTrue(hasText(manager.window.decorView, "手动状态"))
        assertTrue(hasText(manager.window.decorView, "未下载"))
    }
}