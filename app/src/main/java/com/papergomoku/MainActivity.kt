package com.papergomoku

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputLayout
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.EngineException
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.Strength
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.ui.AnalysisActivity
import com.papergomoku.ui.BoardView
import com.papergomoku.ui.CoachActivity
import com.papergomoku.ui.ManagerActivity
import com.papergomoku.ui.ReviewActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 全自动五子棋辅助：
 *  - 打开时询问「这次你是执白还是黑」；
 *  - 选黑棋（先手）后 AI 立即自动算第一手并落子；选白棋则等用户录入对方黑棋第一手；
 *  - 之后用户只需点击棋盘录入对方落子，AI 自动计算并落好自己这一手（不需要切黑白、不需要点推荐）；
 *  - 「悔棋」一次撤回最近一轮（对方落子 + AI 应手）。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var boardView: BoardView
    private lateinit var tvEngineStatus: TextView
    private lateinit var tvBoardSize: TextView
    private lateinit var tvGameSummary: TextView
    private lateinit var tvResult: TextView
    private lateinit var progressAnalyze: LinearProgressIndicator
    private lateinit var toggleStrength: MaterialButtonToggleGroup
    private lateinit var autoPanel: View
    private lateinit var proPanel: View
    private lateinit var progressPro: LinearProgressIndicator
    private lateinit var tvProBoardInfo: TextView
    private lateinit var tvProResult: TextView
    private lateinit var tvProLive: TextView
    private lateinit var btnProTier: TextView
    private lateinit var btnProAnalyze: TextView
    private lateinit var btnProCancel: TextView
    private lateinit var btnModeAuto: TextView
    private lateinit var btnModePro: TextView
    private lateinit var btnProBlack: TextView
    private lateinit var btnProWhite: TextView
    private lateinit var btnEntryBlack: TextView
    private lateinit var btnEntryWhite: TextView

    private lateinit var state: GameState
    private lateinit var engine: GomokuEngine
    private val prefs by lazy { getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE) }
    private lateinit var proSettings: ProSettings
    private var proMode = false
    private var analyzeColor = GameState.BLACK
    private var entryColor = GameState.BLACK
    private var proAnalyzeJob: Job? = null
    private var liveReviewJob: Job? = null
    private var proRequestId = 0

    /** AI（也就是用户参考的一方）本局执的颜色：BLACK / WHITE；0 表示尚未选择。 */
    private var myColor = 0
    private var recommendation: Recommendation? = null
    private var analyzeJob: Job? = null
    private var analyzeRequestId = 0
    private var suppressToggleEvents = false
    private var pendingAutoAfterInstall = false
    private var downloadJob: Job? = null
    private var downloadDialog: AlertDialog? = null
    private var sideDialog: AlertDialog? = null

    private val pageLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        consumePendingFocus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyWindowInsets()

        state = GameState.deserialize(prefs.getString(KEY_STATE, null)) ?: GameState()
        myColor = prefs.getInt(KEY_MY_COLOR, 0).takeIf { it == GameState.BLACK || it == GameState.WHITE } ?: 0
        proSettings = ProSettings(this)
        proMode = proSettings.proMode
        analyzeColor = proSettings.analyzeColor
        entryColor = proSettings.entryColor
        if (proMode) state.toMove = analyzeColor
        engine = engineFactory(this)

        bindViews()
        setupListeners()
        applyModeUi()

        boardView.bindState(state)
        syncStrengthControls()
        refreshBoardVisuals()
        refreshEngineStatus()

        if (proMode) {
            refreshProUi()
            if (state.history.isEmpty()) {
                tvProResult.text = "专业模式：点交叉点录入黑白棋子（可分别切换「分析方」和「录入颜色」），选档位后点「开始分析」。"
                tvProResult.setTextColor(color(R.color.ink_soft))
            }
        } else if (myColor == 0 || state.history.isEmpty()) {
            // 首次打开或空棋盘：先问「这次你是执白还是黑？」
            window.decorView.post { if (!isFinishing && !isDestroyed) showSideDialog(allowCancel = false) }
        } else {
            resumeSavedGame()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::boardView.isInitialized) consumePendingFocus()
    }

    override fun onPause() {
        super.onPause()
        saveState()
    }

    override fun onDestroy() {
        analyzeRequestId++
        proRequestId++
        analyzeJob?.cancel()
        proAnalyzeJob?.cancel()
        liveReviewJob?.cancel()
        downloadJob?.cancel()
        downloadDialog?.dismiss()
        sideDialog?.dismiss()
        sideDialog = null
        super.onDestroy()
    }

    private fun applyWindowInsets() {
        val root = findViewById<View>(R.id.root)
        val originalTop = root.paddingTop
        val originalBottom = root.paddingBottom
        val originalLeft = root.paddingLeft
        val originalRight = root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(
                left = originalLeft + bars.left,
                top = originalTop + bars.top,
                right = originalRight + bars.right,
                bottom = originalBottom + bars.bottom
            )
            insets
        }
    }

    private fun bindViews() {
        boardView = findViewById(R.id.boardView)
        tvEngineStatus = findViewById(R.id.tvEngineStatus)
        tvBoardSize = findViewById(R.id.tvBoardSize)
        tvGameSummary = findViewById(R.id.tvGameSummary)
        tvResult = findViewById(R.id.tvResult)
        progressAnalyze = findViewById(R.id.progressAnalyze)
        toggleStrength = findViewById(R.id.toggleStrength)
        autoPanel = findViewById(R.id.autoPanel)
        proPanel = findViewById(R.id.proPanel)
        progressPro = findViewById(R.id.progressPro)
        tvProBoardInfo = findViewById(R.id.tvProBoardInfo)
        tvProResult = findViewById(R.id.tvProResult)
        tvProLive = findViewById(R.id.tvProLive)
        btnProTier = findViewById(R.id.btnProTier)
        btnProAnalyze = findViewById(R.id.btnProAnalyze)
        btnProCancel = findViewById(R.id.btnProCancel)
        btnModeAuto = findViewById(R.id.btnModeAuto)
        btnModePro = findViewById(R.id.btnModePro)
        btnProBlack = findViewById(R.id.btnProBlack)
        btnProWhite = findViewById(R.id.btnProWhite)
        btnEntryBlack = findViewById(R.id.btnEntryBlack)
        btnEntryWhite = findViewById(R.id.btnEntryWhite)
    }

    private fun setupListeners() {
        tvEngineStatus.setOnClickListener {
            if (EngineAssets.hasValidAssets(this)) showEngineInfoDialog() else showEnginePrompt()
        }
        tvBoardSize.setOnClickListener { showBoardSizeDialog() }
        findViewById<View>(R.id.btnInfo).setOnClickListener { showHelpDialog() }

        findViewById<View>(R.id.btnZoomIn).setOnClickListener { boardView.zoomIn() }
        findViewById<View>(R.id.btnZoomOut).setOnClickListener { boardView.zoomOut() }
        findViewById<View>(R.id.btnZoomReset).setOnClickListener { boardView.resetViewport() }

        boardView.onIntersectionTap = { x, y -> onBoardTapped(x, y) }
        boardView.onStoneLongPress = { x, y ->
            if (proMode) onProStoneLongPress(x, y) else toast("自动对弈时请用下方「悔棋」撤回")
        }

        toggleStrength.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressToggleEvents) return@addOnButtonCheckedListener
            val newStrength = strengthFromButtonId(checkedId)
            if (state.strength == newStrength) return@addOnButtonCheckedListener
            val wasAiTurn = myColor != 0 && currentTurn() == myColor &&
                state.findWinLine() == null && !state.isFull()
            state.strength = newStrength
            saveState()
            if (wasAiTurn) {
                // 正在思考或等待 AI 落子时切强度：取消旧搜索，立即按新强度重算。
                cancelAnalysis()
                startAiMove()
            }
        }

        findViewById<View>(R.id.btnUndo).setOnClickListener { undoLastRound() }
        findViewById<View>(R.id.btnNewGame).setOnClickListener {
            if (proMode) confirmClearProBoard() else showSideDialog(allowCancel = true)
        }

        // ---------- v2 模式切换与独立页面 ----------
        btnModeAuto.setOnClickListener { requestSwitchToAuto() }
        btnModePro.setOnClickListener { switchToProMode() }
        findViewById<View>(R.id.btnOpenAnalysis).setOnClickListener { openPage(AnalysisActivity::class.java) }
        btnProOpenAnalysisListener()
        findViewById<View>(R.id.btnOpenCoach).setOnClickListener { openPage(CoachActivity::class.java) }
        findViewById<View>(R.id.btnOpenReview).setOnClickListener { openPage(ReviewActivity::class.java) }
        findViewById<View>(R.id.btnOpenManager).setOnClickListener { openPage(ManagerActivity::class.java) }

        // ---------- v2 专业分析面板 ----------
        btnProBlack.setOnClickListener { setAnalyzeColor(GameState.BLACK) }
        btnProWhite.setOnClickListener { setAnalyzeColor(GameState.WHITE) }
        btnEntryBlack.setOnClickListener { setEntryColor(GameState.BLACK) }
        btnEntryWhite.setOnClickListener { setEntryColor(GameState.WHITE) }
        btnProTier.setOnClickListener { showTierDialog() }
        btnProAnalyze.setOnClickListener { startProAnalysis() }
        btnProCancel.setOnClickListener {
            if (proAnalyzeJob?.isActive == true) {
                tvProResult.text = "正在停止分析，保留已完成的部分结果…"
                proAnalyzeJob?.cancel()
            }
        }
        findViewById<View>(R.id.btnProUndo).setOnClickListener { undoProMove() }
        findViewById<View>(R.id.btnProClear).setOnClickListener { confirmClearProBoard() }
    }

    private fun btnProOpenAnalysisListener() {
        findViewById<View>(R.id.btnProOpenAnalysis).setOnClickListener { openPage(AnalysisActivity::class.java) }
    }

    // ---------------------------------------------------------------- 执黑 / 执白选择

    private fun showSideDialog(allowCancel: Boolean) {
        if (isFinishing) return
        sideDialog?.dismiss()
        val view = layoutInflater.inflate(R.layout.dialog_choose_side, null)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.side_dialog_title)
            .setView(view)
            .setCancelable(allowCancel)
        if (allowCancel) builder.setNegativeButton("取消", null)
        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(allowCancel)
        view.findViewById<View>(R.id.btnChooseBlack).setOnClickListener {
            dialog.dismiss()
            if (sideDialog === dialog) sideDialog = null
            chooseSide(GameState.BLACK)
        }
        view.findViewById<View>(R.id.btnChooseWhite).setOnClickListener {
            dialog.dismiss()
            if (sideDialog === dialog) sideDialog = null
            chooseSide(GameState.WHITE)
        }
        view.findViewById<View>(R.id.btnChooseProMode)?.setOnClickListener {
            dialog.dismiss()
            if (sideDialog === dialog) sideDialog = null
            enterProModeFromDialog()
        }
        dialog.setOnDismissListener { if (sideDialog === dialog) sideDialog = null }
        sideDialog = dialog
        dialog.show()
    }

    private fun chooseSide(color: Int) {
        cancelAnalysis()
        cancelProJobs()
        if (proMode) {
            proMode = false
            proSettings.proMode = false
            applyModeUi()
        }
        pendingAutoAfterInstall = false
        myColor = color
        recommendation = null
        state.clear()
        state.toMove = color
        ProStore.clearAnalysisForBoardChange()
        prefs.edit().putInt(KEY_MY_COLOR, color).putString(KEY_STATE, state.serialize()).commit()
        boardView.setRecommendation(null)
        boardView.setWinLine(null)
        boardView.clearProOverlays()
        boardView.resetViewport()
        refreshBoardVisuals()
        if (color == GameState.BLACK) {
            // 先手黑棋：AI 立即自动计算并落下第一手。
            startAiMove()
        } else {
            // 后手白棋：先等待用户录入对方黑棋第一手。
            showWaitingForOpponent(initial = true)
            if (!EngineAssets.hasValidAssets(this)) {
                pendingAutoAfterInstall = false
                showEnginePrompt()
            }
        }
    }

    private fun resumeSavedGame() {
        val win = state.findWinLine()
        if (win != null) {
            showGameOver(win)
        } else if (state.isFull()) {
            showDraw()
        } else if (currentTurn() == myColor) {
            window.decorView.post { if (!isFinishing && !isDestroyed) startAiMove() }
        } else {
            showWaitingForOpponent(initial = state.history.isEmpty())
        }
    }

    // ---------------------------------------------------------------- 棋盘交互：只录对方落子，AI 全自动

    private fun currentTurn(): Int {
        val last = state.history.lastOrNull()
        return if (last == null) GameState.BLACK else GameState.opponent(last.color)
    }

    private fun opponentColor(): Int = GameState.opponent(myColor)

    private fun onBoardTapped(x: Int, y: Int) {
        if (proMode) {
            onProBoardTapped(x, y)
            return
        }
        if (myColor == 0) return
        if (analyzeJob?.isActive == true && currentTurn() == myColor) {
            toast("AI 正在计算${GameState.colorName(myColor)}，请稍候")
            return
        }
        val win = state.findWinLine()
        if (win != null) {
            toast("本局已结束，请点「新开一局」")
            return
        }
        if (state.isFull()) {
            toast("棋盘已满，请点「新开一局」")
            return
        }
        if (currentTurn() == myColor) {
            // 轮到 AI（例如上次引擎资源未就绪或分析失败）：点棋盘重试，而不是错误地录入对方棋子。
            startAiMove()
            return
        }
        val existing = state.stoneAt(x, y)
        if (existing != GameState.EMPTY) {
            toast("${Coord.name(x, y)} 已有${GameState.colorName(existing)}，请点空交叉点")
            return
        }
        val color = opponentColor()
        if (state.place(x, y, color)) {
            recommendation = null
            boardView.setRecommendation(null)
            boardView.setWinLine(null)
            refreshBoardVisuals()
            saveState()
            val winNow = state.findWinLine()
            if (winNow != null) {
                showGameOver(winNow)
                return
            }
            if (state.isFull()) {
                showDraw()
                return
            }
            // 对方一落子，立即自动计算并落下 AI 这一手。
            startAiMove()
        }
    }

    /** 悔棋：一次撤回最近一轮（对方上一手 + AI 应手）；只有对方落子时撤回该手；只有 AI 开局第一手时撤回并重算。 */
    private fun undoLastRound() {
        if (myColor == 0) return
        cancelAnalysis()
        pendingAutoAfterInstall = false
        val removed = ArrayList<Move>()
        if (state.history.lastOrNull()?.color == myColor) {
            state.undo()?.let { removed.add(it) }
        }
        if (state.history.lastOrNull()?.color == opponentColor()) {
            state.undo()?.let { removed.add(it) }
        }
        recommendation = null
        boardView.setRecommendation(null)
        boardView.setWinLine(null)
        if (removed.isEmpty()) {
            toast("还没有可悔棋的落子")
            refreshBoardVisuals()
            return
        }
        refreshBoardVisuals()
        saveState()
        val desc = removed.joinToString("、") { "${GameState.colorName(it.color)} ${Coord.name(it.x, it.y)}" }
        toast("已悔棋：撤回 $desc")
        if (currentTurn() == myColor) {
            // 例如撤回黑棋开局第一手后，重新自动计算第一手。
            startAiMove()
        } else {
            showWaitingForOpponent(initial = state.history.isEmpty())
        }
    }

    // ---------------------------------------------------------------- AI 自动分析并落子

    private fun startAiMove() {
        if (myColor == 0) return
        if (analyzeJob?.isActive == true) return
        val win = state.findWinLine()
        if (win != null) {
            showGameOver(win)
            return
        }
        if (state.isFull()) {
            showDraw()
            return
        }
        if (currentTurn() != myColor) {
            showWaitingForOpponent()
            return
        }
        if (!EngineAssets.hasValidAssets(this)) {
            pendingAutoAfterInstall = true
            setResult("需要下载 Rapfi 引擎资源，下载完成后会自动计算${GameState.colorName(myColor)}的落手。\n点击右上角「引擎未下载」也可重新打开下载。", R.color.ink_soft)
            showEnginePrompt()
            return
        }

        cancelAnalysis()
        val request = AnalysisRequest(
            cols = state.cols,
            rows = state.rows,
            stones = state.stones(),
            analyzingColor = myColor,
            strength = state.strength
        )
        val requestVersion = state.version
        val requestId = ++analyzeRequestId

        recommendation = null
        boardView.setRecommendation(null)
        boardView.setWinLine(null)
        showAnalyzingUi(true)
        setResult("AI 正在计算${GameState.colorName(myColor)}的最佳落手（${request.strength.label}）…", R.color.ink_soft)

        val job = lifecycleScope.launch {
            try {
                val rec = withContext(Dispatchers.IO) {
                    engine.analyze(request) { completed, total ->
                        runOnUiThread {
                            // 分析结束/落子完成后，迟到的进度回调不得覆盖最终“推荐：…”结果。
                            if (requestId != analyzeRequestId || analyzeJob?.isActive != true || isFinishing) return@runOnUiThread
                            if (total > 1) {
                                tvResult.text = "Rapfi 分段分析中：$completed / $total 个局部棋盘…"
                            } else {
                                tvResult.text = "AI 正在计算${GameState.colorName(myColor)}的最佳落手（${request.strength.label}）…"
                            }
                        }
                    }
                }
                if (requestId != analyzeRequestId || state.version != requestVersion) return@launch
                if (rec.color != myColor || !state.inBoard(rec.x, rec.y) || state.stoneAt(rec.x, rec.y) != GameState.EMPTY) {
                    throw EngineException("推荐坐标不在当前有效空位内，已拒绝采用")
                }
                if (!state.place(rec.x, rec.y, rec.color)) {
                    throw EngineException("无法在推荐位置落子")
                }
                recommendation = rec
                // AI 已落子：立即释放搜索状态，保证用户紧接着录入对方下一手时不会被误判为“AI 仍在计算”。
                analyzeJob = null
                showAnalyzingUi(false)
                val opening = state.history.size == 1
                val winAfter = state.findWinLine()
                refreshBoardVisuals()
                val seconds = String.format(Locale.US, "%.1f", rec.elapsedMs / 1000.0)
                val base = "推荐：${GameState.colorName(rec.color)} ${rec.coord}（第 ${rec.x + 1} 列，第 ${rec.y + 1} 行）\n" +
                    "${rec.strength.label} · $seconds 秒 · ${rec.modeDescription()}"
                val next = when {
                    winAfter != null -> "${GameState.colorName(rec.color)}已五连获胜！点击「新开一局」"
                    state.isFull() -> "棋盘已满，平局。点击「新开一局」"
                    opening && rec.color == GameState.BLACK -> "先手第一手已自动落子；请在棋盘上录入对方白棋落子"
                    else -> "已自动落子；请在棋盘上录入对方${GameState.colorName(opponentColor())}落子"
                }
                setResult("$base\n$next", R.color.accent_dark)
                saveState()
            } catch (e: CancellationException) {
                // 悔棋、新开一局、改尺寸、切换强度或退出时取消，由后续流程接管界面
            } catch (e: Exception) {
                if (requestId == analyzeRequestId && !isFinishing) {
                    analyzeJob = null
                    showAnalyzingUi(false)
                    recommendation = null
                    boardView.setRecommendation(null)
                    refreshBoardVisuals()
                    setResult("分析失败：${e.message ?: "未知错误"}\n点击棋盘可重试，或点「悔棋」撤回上一手", R.color.error)
                }
            } finally {
                if (requestId == analyzeRequestId) {
                    analyzeJob = null
                    showAnalyzingUi(false)
                    updateSummary()
                }
            }
        }
        // 若协程在极快路径下已同步完成，不要把已结束的 Job 重新写回 analyzeJob（否则会干扰迟到进度回调的拦截）。
        if (job.isActive) analyzeJob = job else if (analyzeJob === job) analyzeJob = null
        if (requestId == analyzeRequestId) updateSummary()
    }

    private fun cancelAnalysis() {
        analyzeRequestId++
        analyzeJob?.cancel()
        analyzeJob = null
        if (::progressAnalyze.isInitialized) showAnalyzingUi(false)
    }

    private fun showAnalyzingUi(running: Boolean) {
        progressAnalyze.visibility = if (running) View.VISIBLE else View.GONE
    }

    private fun showWaitingForOpponent(initial: Boolean = false) {
        if (myColor == 0) return
        val op = opponentColor()
        val line = if (initial || state.history.isEmpty()) {
            "请录入对方（${GameState.colorName(op)}）的第一手落子"
        } else {
            "请录入对方（${GameState.colorName(op)}）在纸上的落子位置"
        }
        setResult("$line\n点棋盘交叉点即可录入；AI 随后自动计算并落下${GameState.colorName(myColor)}。", R.color.ink_soft)
    }

    private fun showGameOver(win: List<Move>) {
        refreshBoardVisuals()
        val winner = win.firstOrNull()?.color ?: return
        val msg = if (winner == myColor) {
            "${GameState.colorName(winner)}已五连，AI 获胜！\n点击「新开一局」再来。"
        } else {
            "对方（${GameState.colorName(winner)}）已五连，本局结束。\n点击「新开一局」再来。"
        }
        setResult(msg, if (winner == myColor) R.color.accent_dark else R.color.error)
    }

    private fun showDraw() {
        refreshBoardVisuals()
        setResult("棋盘已满，平局。\n点击「新开一局」再来。", R.color.accent_dark)
    }

    // ---------------------------------------------------------------- 界面同步

    private fun syncStrengthControls() {
        suppressToggleEvents = true
        toggleStrength.check(strengthButtonId(state.strength))
        suppressToggleEvents = false
        tvBoardSize.text = "${state.cols}×${state.rows} ▾"
        updateSummary()
    }

    private fun refreshBoardVisuals() {
        if (proMode) state.toMove = analyzeColor
        boardView.bindState(state)
        val win = state.findWinLine()
        boardView.setRecommendation(recommendation)
        boardView.setWinLine(win)
        boardView.invalidate()
        runCatching { ProStore.updateBoard(state.copyState()) }
        if (proMode && ::tvProBoardInfo.isInitialized) refreshProUi()
        updateSummary()
        val size = if (state.cols == state.rows) "${state.cols}×${state.rows}" else "${state.cols} 列 × ${state.rows} 行"
        boardView.contentDescription = "五子棋棋盘，$size，当前 ${state.history.size} 颗棋子"
    }

    private fun updateSummary() {
        if (!::tvGameSummary.isInitialized) return
        if (proMode) {
            val win = state.findWinLine()
            val extra = when {
                win != null -> " · ${GameState.colorName(win.first().color)}五连"
                state.isFull() -> " · 棋盘已满"
                else -> ""
            }
            tvGameSummary.text = "专业模式 · 第 ${state.history.size} 手 · 分析${GameState.colorName(analyzeColor)}$extra"
            return
        }
        if (myColor == 0) {
            tvGameSummary.text = getString(R.string.side_not_chosen)
            return
        }
        val mine = if (myColor == GameState.BLACK) "黑" else "白"
        val win = state.findWinLine()
        val phase = when {
            win != null -> "${GameState.colorName(win.first().color)}五连"
            state.isFull() -> "棋盘已满"
            analyzeJob?.isActive == true -> "AI 正在计算${GameState.colorName(myColor)}"
            currentTurn() == myColor -> "等待 AI 落子"
            else -> "请录入对方（${GameState.colorName(currentTurn())}）"
        }
        tvGameSummary.text = "第 ${state.history.size} 手 · AI 执$mine · $phase"
    }

    private fun setResult(text: String, colorRes: Int) {
        tvResult.text = text
        tvResult.setTextColor(color(colorRes))
    }

    private fun saveState() {
        prefs.edit().putString(KEY_STATE, state.serialize()).apply()
    }

    private fun refreshEngineStatus() {
        val ready = EngineAssets.hasValidAssets(this)
        if (ready) {
            tvEngineStatus.text = getString(R.string.engine_ready)
            tvEngineStatus.setBackgroundResource(R.drawable.bg_pill_ok)
            tvEngineStatus.setTextColor(color(R.color.status_ok_text))
        } else {
            tvEngineStatus.text = getString(R.string.engine_missing)
            tvEngineStatus.setBackgroundResource(R.drawable.bg_pill_warn)
            tvEngineStatus.setTextColor(color(R.color.status_warn_text))
        }
    }

    // ---------------------------------------------------------------- 引擎资源下载

    private fun showEnginePrompt() {
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle("准备离线引擎")
            .setMessage(
                "首次使用需要下载 Rapfi 专业五子棋引擎资源（约 9.7 MB）。\n\n" +
                    "下载完成后保存在手机本地，之后断网也能自动算棋，无需账号或登录。"
            )
            .setPositiveButton("开始下载") { _, _ -> startEngineDownload() }
            .setNegativeButton("稍后") { _, _ -> onEnginePromptDismissed() }
            .setOnCancelListener { onEnginePromptDismissed() }
            .show()
    }

    private fun onEnginePromptDismissed() {
        pendingAutoAfterInstall = false
        refreshEngineStatus()
    }

    private fun startEngineDownload() {
        if (isFinishing) return
        downloadJob?.cancel()
        downloadDialog?.dismiss()

        val padding = dp(22)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, dp(10), padding, dp(4))
        }
        val tvMessage = TextView(this).apply {
            text = "正在连接服务器…"
            textSize = 14f
            setTextColor(color(R.color.ink_soft))
        }
        val progress = LinearProgressIndicator(this).apply {
            max = 100
            isIndeterminate = false
            setProgressCompat(0, false)
            trackThickness = dp(6)
            setIndicatorColor(color(R.color.accent))
            trackColor = color(R.color.paper_line)
        }
        val tvBytes = TextView(this).apply {
            text = "0% · 0.00 MB / 9.18 MB"
            textSize = 12f
            setTextColor(color(R.color.ink_soft))
        }
        container.addView(tvMessage)
        container.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        container.addView(tvBytes, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("下载 Rapfi 引擎资源")
            .setView(container)
            .setCancelable(false)
            .setNegativeButton("取消", null)
            .create()
        downloadDialog = dialog
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            downloadJob?.cancel()
            dialog.dismiss()
            if (downloadDialog === dialog) downloadDialog = null
            refreshEngineStatus()
        }

        downloadJob = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    EngineAssets.downloadAndInstall(
                        applicationContext,
                        onProgress = { downloaded, total ->
                            runOnUiThread {
                                if (downloadDialog !== dialog || !dialog.isShowing) return@runOnUiThread
                                val safeTotal = if (total > 0) total else EngineAssets.ASSET_SIZE
                                val percent = ((downloaded * 100L) / safeTotal).coerceIn(0L, 100L).toInt()
                                progress.setProgressCompat(percent, true)
                                tvMessage.text = "正在下载并校验引擎资源…"
                                tvBytes.text = "$percent% · ${formatMb(downloaded)} / ${formatMb(safeTotal)}"
                            }
                        },
                        isCancelled = { !isActive }
                    )
                }
                if (downloadDialog === dialog) downloadDialog = null
                dialog.dismiss()
                refreshEngineStatus()
                toast("离线引擎已就绪，后续断网也能自动算棋")
                if (pendingAutoAfterInstall) {
                    pendingAutoAfterInstall = false
                    startAiMove()
                }
            } catch (e: CancellationException) {
                if (downloadDialog === dialog) downloadDialog = null
                dialog.dismiss()
                refreshEngineStatus()
            } catch (e: Exception) {
                if (downloadDialog === dialog) downloadDialog = null
                dialog.dismiss()
                refreshEngineStatus()
                if (isActive) showDownloadFailed(e.message ?: "网络连接失败")
            }
        }
    }

    private fun showDownloadFailed(message: String) {
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle("下载失败")
            .setMessage("$message\n\n请检查网络后重试。也可以使用安装包内置的备用引擎资源（同样完整、可离线使用）。")
            .setPositiveButton("重试") { _, _ -> startEngineDownload() }
            .setNeutralButton("使用内置备用资源") { _, _ -> installBundledFallback() }
            .setNegativeButton("取消") { _, _ -> onEnginePromptDismissed() }
            .setOnCancelListener { onEnginePromptDismissed() }
            .show()
    }

    private fun installBundledFallback() {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { EngineAssets.installBundledFallback(applicationContext) }
                refreshEngineStatus()
                toast("已启用内置备用引擎资源，可离线使用")
                if (pendingAutoAfterInstall) {
                    pendingAutoAfterInstall = false
                    startAiMove()
                }
            } catch (e: Exception) {
                refreshEngineStatus()
                showDownloadFailed("内置资源安装失败：${e.message ?: "未知错误"}")
            }
        }
    }

    private fun showEngineInfoDialog() {
        val ready = EngineAssets.hasValidAssets(this)
        val message = if (ready) {
            "引擎状态：已就绪（离线可用）\n" +
                "引擎：Rapfi 0.44.01 · Freestyle 自由五子棋（无禁手）\n" +
                "资源：config.toml + 基础模型 + freestyle NNUE 权重\n" +
                "本地目录：files/rapfi\n" +
                "所需联网：仅首次下载，之后完全离线\n\n" +
                "棋盘适配：Rapfi 官方仅支持 5–22 的正方形棋盘（RECTSTART 不受支持）。两边都不超过 22 的任意矩形用正方形承载棋盘整盘精确分析，填充格全部封禁；任一边超过 22 时用最多 4 个 22×22 重叠窗口分段分析，落点始终限制在实际棋盘内。"
        } else {
            "引擎资源尚未下载。点击「开始下载」获取；没有网络时可在失败后选择安装包内置的备用资源。"
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("Rapfi 离线引擎")
            .setMessage(message)
            .setPositiveButton("关闭", null)
        if (ready) {
            builder.setNeutralButton("重新下载") { _, _ -> startEngineDownload() }
        } else {
            builder.setNeutralButton("开始下载") { _, _ -> startEngineDownload() }
        }
        builder.show()
    }

    // ---------------------------------------------------------------- 棋盘尺寸对话框

    private fun showBoardSizeDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_board_size, null)
        val etCols = view.findViewById<EditText>(R.id.etCols)
        val etRows = view.findViewById<EditText>(R.id.etRows)
        val layoutCols = view.findViewById<TextInputLayout>(R.id.layoutCols)
        val layoutRows = view.findViewById<TextInputLayout>(R.id.layoutRows)
        val chipGroup = view.findViewById<ChipGroup>(R.id.chipPresets)
        val tvPreview = view.findViewById<TextView>(R.id.tvSizePreview)
        val tvError = view.findViewById<TextView>(R.id.tvSizeError)

        val presetIds = mapOf(
            R.id.chip10 to 10,
            R.id.chip12 to 12,
            R.id.chip15 to 15,
            R.id.chip20 to 20,
            R.id.chip25 to 25,
            R.id.chip30 to 30
        )

        etCols.setText(state.cols.toString())
        etRows.setText(state.rows.toString())

        var updatingChips = false
        fun updatePreview() {
            val c = etCols.text.toString().toIntOrNull()
            val r = etRows.text.toString().toIntOrNull()
            if (c != null && r != null && c in GameState.MIN_SIZE..GameState.MAX_SIZE && r in GameState.MIN_SIZE..GameState.MAX_SIZE) {
                tvPreview.text = "当前设置：$c 列 × $r 行"
                tvError.visibility = View.GONE
                layoutCols.error = null
                layoutRows.error = null
            } else {
                tvPreview.text = "当前设置：请输入 5–40 的整数"
            }
            updatingChips = true
            val matched = if (c != null && c == r) presetIds.entries.firstOrNull { it.value == c }?.key else null
            if (matched != null) chipGroup.check(matched) else chipGroup.clearCheck()
            updatingChips = false
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updatePreview()
        }
        etCols.addTextChangedListener(watcher)
        etRows.addTextChangedListener(watcher)

        chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (updatingChips) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val n = presetIds[id] ?: return@setOnCheckedStateChangeListener
            etCols.setText(n.toString())
            etRows.setText(n.toString())
        }
        updatePreview()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("棋盘尺寸")
            .setView(view)
            .setPositiveButton("应用", null)
            .setNegativeButton("取消", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val c = etCols.text.toString().toIntOrNull()
                val r = etRows.text.toString().toIntOrNull()
                val colsOk = c != null && c in GameState.MIN_SIZE..GameState.MAX_SIZE
                val rowsOk = r != null && r in GameState.MIN_SIZE..GameState.MAX_SIZE
                layoutCols.error = if (colsOk) null else "请输入 5–40"
                layoutRows.error = if (rowsOk) null else "请输入 5–40"
                if (!colsOk || !rowsOk) {
                    tvError.text = "列数和行数都必须是 5–40 之间的整数"
                    tvError.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                tvError.visibility = View.GONE
                dialog.dismiss()
                applyBoardSize(c!!, r!!)
            }
        }
        dialog.show()
    }

    private fun applyBoardSize(newCols: Int, newRows: Int) {
        if (newCols == state.cols && newRows == state.rows) {
            toast("棋盘尺寸没有变化")
            return
        }
        if (state.history.isEmpty()) {
            changeBoardSize(newCols, newRows)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("修改棋盘尺寸")
            .setMessage(
                "将从 ${state.cols}×${state.rows} 改为 $newCols 列 × $newRows 行。\n\n" +
                    "修改尺寸需要清空当前棋局（已有 ${state.history.size} 颗棋子），避免旧棋子坐标错乱。是否继续？"
            )
            .setPositiveButton("清空并应用") { _, _ -> changeBoardSize(newCols, newRows) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun changeBoardSize(newCols: Int, newRows: Int) {
        cancelAnalysis()
        cancelProJobs()
        recommendation = null
        pendingAutoAfterInstall = false
        state.changeSize(newCols, newRows)
        if (proMode) state.toMove = analyzeColor
        ProStore.clearAnalysisForBoardChange()
        boardView.setRecommendation(null)
        boardView.setWinLine(null)
        boardView.clearProOverlays()
        boardView.bindState(state)
        boardView.resetViewport()
        syncStrengthControls()
        refreshBoardVisuals()
        saveState()
        toast("棋盘已切换为 $newCols 列 × $newRows 行")
        if (proMode) {
            tvProResult.text = "棋盘已切换为 $newCols 列 × $newRows 行，已清空棋局。请录入棋子后重新分析。"
            tvProResult.setTextColor(color(R.color.ink_soft))
            tvProLive.text = "对手实时评价：录入对方棋子后自动评价最近一手"
            return
        }
        if (myColor == 0) {
            showSideDialog(allowCancel = false)
            return
        }
        // 新棋盘沿用本局执黑/执白：执黑自动下第一手，执白等待录入对方第一手。
        if (currentTurn() == myColor) {
            startAiMove()
        } else {
            showWaitingForOpponent(initial = true)
        }
    }

    // ---------------------------------------------------------------- 帮助与许可

    private fun showHelpDialog() {
        val message = "【双模式】顶部可在「全自动代脑」与「专业分析」之间切换。\n\n" +
            "【全自动代脑】打开先回答「这次你是执白还是黑？」。黑棋先手时 AI 自动下第一手；之后你只点纸上对方落子位置，AI 自动计算并落好自己这一手，无需切换黑白或点推荐。橙色光圈和「推荐」标签就是 AI 落子位置；「悔棋」一次撤回最近一轮。\n\n" +
            "【专业分析】手动自由录入黑/白（可切换录入颜色，长按棋子移除）、自由选择分析方与 Instant / Standard / High / Extra High / Ultra Max 档位；点「开始分析」调用 Rapfi + 兼容的 PentaZen/blupig，并给出最多 3 个候选、引擎指标、威胁与未校准胜率区间。\n\n" +
            "【独立页面】顶部进入：AI 战局分析（完整详情/战术顾问与危险预警/双方盘面统计/引擎与本地语言模型意见/未校准胜率与平局留空说明）、教练（Qwen2.5 本地讲解或规则化回退）、整盘复盘（逐手重建历史局面评价双方表现）、引擎/模型管理（下载/暂停/继续/校验/删除、手动启停、固定局面+真实自对弈初测、本地语言模型两道固定题实测排名）。\n\n" +
            "【棋盘与离线】尺寸 5–40，行列独立，修改尺寸会先确认清空。大棋盘可双指缩放/拖动，点候选或复盘棋步可定位放大。三引擎二进制随 APK 提供；语言模型需在管理页手动下载并 SHA-256 校验，之后完全离线。\n\n" +
            "【事实边界】胜率尚未完成目标机型校准，只显示「未校准估算·低可信度」，平局概率不伪造；PentaZen 仅支持 15×15 标准交替局面，blupig 仅支持 15–20 路正方形，不兼容时会跳过并写明原因；Rapfi 超 22 路为最多 4 个重叠窗口分段分析。引擎/模型测试均在本机真实运行并标注小样本局限。"
        MaterialAlertDialogBuilder(this)
            .setTitle("使用说明（v2.0 双模式）")
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .setNeutralButton("引擎与开源许可") { _, _ -> showLicenseDialog() }
            .show()
    }

    private fun showLicenseDialog() {
        val message = "Rapfi 0.44.01（GNU GPL v3.0）\nhttps://github.com/dhbloo/rapfi —— 对应源码随交付工程 third_party/rapfi/ 提供。\n\n" +
            "PentaZen 0.4.18（原创部分 MIT；Stockfish 衍生部分 GPL-3.0）\nhttps://github.com/sun-yuliang/PentaZen —— 对应源码随交付工程 third_party/PentaZen/ 提供。\n\n" +
            "blupig-gomoku（GNU GPL v3.0）\nhttps://github.com/yunzhu-li/blupig-gomoku —— 对应源码随交付工程 third_party/blupig-gomoku/ 提供。\n\n" +
            "llama.cpp（MIT License）\nhttps://github.com/ggml-org/llama.cpp —— 用于在手机本地 CPU 运行 GGUF 语言模型。\n\n" +
            "本地语言模型（均为 Apache-2.0，文件不随 APK 分发，由用户主动下载并校验）：\n• Qwen2.5-1.5B-Instruct-GGUF（Qwen，阿里）\n• DeepSeek-R1-Distill-Qwen-1.5B-GGUF（unsloth 转换）\n• MiniCPM4-0.5B-QAT-Int4-GGUF（OpenBMB）\n\n" +
            "AndroidX、Material Components 等遵循 Apache License 2.0；完整许可证文本与模型/引擎来源清单随工程 licenses/ 与交付文档提供。"
        MaterialAlertDialogBuilder(this)
            .setTitle("引擎与开源许可 / 模型来源")
            .setMessage(message)
            .setPositiveButton("关闭", null)
            .show()
    }

    // ================================================================ v2 双模式与专业分析

    private fun cancelProJobs() {
        proRequestId++
        proAnalyzeJob?.cancel()
        proAnalyzeJob = null
        liveReviewJob?.cancel()
        liveReviewJob = null
    }

    private fun setChipSelected(view: TextView, selected: Boolean) {
        view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_outline)
        view.setTextColor(color(if (selected) R.color.accent_dark else R.color.ink_soft))
    }

    private fun applyModeUi() {
        autoPanel.visibility = if (proMode) View.GONE else View.VISIBLE
        proPanel.visibility = if (proMode) View.VISIBLE else View.GONE
        progressAnalyze.visibility = if (!proMode && analyzeJob?.isActive == true) View.VISIBLE else View.GONE
        progressPro.visibility = if (proMode && proAnalyzeJob?.isActive == true) View.VISIBLE else View.GONE
        setChipSelected(btnModeAuto, !proMode)
        setChipSelected(btnModePro, proMode)
        if (::tvGameSummary.isInitialized) updateSummary()
    }

    private fun refreshProUi() {
        if (!::tvProBoardInfo.isInitialized) return
        tvProBoardInfo.text = "专业模式 · ${state.cols}×${state.rows} · 第 ${state.history.size} 手 · 分析${GameState.colorName(analyzeColor)}"
        setChipSelected(btnProBlack, analyzeColor == GameState.BLACK)
        setChipSelected(btnProWhite, analyzeColor == GameState.WHITE)
        setChipSelected(btnEntryBlack, entryColor == GameState.BLACK)
        setChipSelected(btnEntryWhite, entryColor == GameState.WHITE)
        btnProTier.text = "分析档位：${proSettings.tier.label} ▾"
    }

    private fun setAnalyzeColor(color: Int) {
        if (analyzeColor == color) return
        cancelProJobs()
        analyzeColor = color
        proSettings.analyzeColor = color
        entryColor = GameState.opponent(color)
        proSettings.entryColor = entryColor
        state.toMove = color
        clearProAnalysisForBoardChange(keepInstruction = false)
        refreshBoardVisuals()
        saveState()
        tvProResult.text = "分析方已切换为${GameState.colorName(color)}；点击「开始分析」按新视角计算。"
        tvProResult.setTextColor(color(R.color.ink_soft))
    }

    private fun setEntryColor(color: Int) {
        entryColor = color
        proSettings.entryColor = color
        refreshProUi()
        toast("之后点击交叉点将录入${GameState.colorName(color)}")
    }

    private fun showTierDialog() {
        val tiers = AnalysisTier.entries
        val labels = tiers.map { "${it.label}（${it.targetHint}，Rapfi 主力预算 ${it.rapfiPrimaryMs}ms / 最多 ${it.maxDepth} 层）" }.toTypedArray()
        val current = tiers.indexOf(proSettings.tier).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("选择分析档位")
            .setSingleChoiceItems(labels, current) { dialog, which ->
                proSettings.tier = tiers[which]
                refreshProUi()
                tvProResult.text = "分析档位：${tiers[which].label} — ${tiers[which].targetHint}；${if (tiers[which].needsLlm) "包含本地语言模型分析" else "不使用语言模型"}"
                tvProResult.setTextColor(color(R.color.ink_soft))
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun clearProAnalysisForBoardChange(keepInstruction: Boolean = false) {
        if (::boardView.isInitialized) {
            boardView.setRecommendation(null)
            boardView.clearProOverlays()
            boardView.setWinLine(null)
        }
        ProStore.clearAnalysisForBoardChange()
        if (::tvProLive.isInitialized) tvProLive.text = "对手实时评价：录入对方棋子后自动评价最近一手"
        if (!keepInstruction && ::tvProResult.isInitialized) {
            tvProResult.text = "棋盘已变化，请重新点「开始分析」。"
            tvProResult.setTextColor(color(R.color.ink_soft))
        }
    }

    private fun onProBoardTapped(x: Int, y: Int) {
        if (proAnalyzeJob?.isActive == true) {
            toast("正在分析：请先点「停止」再录入棋子")
            return
        }
        val existing = state.stoneAt(x, y)
        if (existing != GameState.EMPTY) {
            toast("${Coord.name(x, y)} 已有${GameState.colorName(existing)}；长按棋子可移除")
            return
        }
        if (state.findWinLine() != null) {
            toast("棋盘已出现五连；可悔棋、清空或新开一局")
            return
        }
        if (state.isFull()) {
            toast("棋盘已满")
            return
        }
        val placedColor = entryColor
        if (!state.place(x, y, placedColor)) return
        state.toMove = analyzeColor
        // 录入后自动切到另一色，连续记录黑白更顺手；仍可手动改回。
        entryColor = GameState.opponent(placedColor)
        proSettings.entryColor = entryColor
        clearProAnalysisForBoardChange()
        refreshBoardVisuals()
        saveState()
        toast("已录入${GameState.colorName(placedColor)} ${Coord.name(x, y)}（第 ${x + 1} 列，第 ${y + 1} 行）")
        val win = state.findWinLine()
        if (win != null) {
            tvProResult.text = "${GameState.colorName(win.first().color)}已五连。可点「悔棋一手」或「清空棋盘」。"
            tvProResult.setTextColor(color(R.color.accent_dark))
            return
        }
        if (placedColor != analyzeColor) scheduleLiveReview()
    }

    private fun onProStoneLongPress(x: Int, y: Int) {
        if (proAnalyzeJob?.isActive == true) {
            toast("正在分析：请先点「停止」再移除棋子")
            return
        }
        val color = state.stoneAt(x, y)
        if (color == GameState.EMPTY) return
        if (state.removeAt(x, y)) {
            state.toMove = analyzeColor
            entryColor = color
            proSettings.entryColor = color
            clearProAnalysisForBoardChange()
            refreshBoardVisuals()
            saveState()
            toast("已移除 ${Coord.name(x, y)} 的${GameState.colorName(color)}")
            if (state.history.isNotEmpty() && state.history.last().color != analyzeColor) scheduleLiveReview()
        }
    }

    private fun undoProMove() {
        if (proAnalyzeJob?.isActive == true) {
            toast("正在分析：请先点「停止」再悔棋")
            return
        }
        val removed = state.undo()
        if (removed == null) {
            toast("还没有可悔棋的棋子")
            return
        }
        state.toMove = analyzeColor
        entryColor = removed.color
        proSettings.entryColor = entryColor
        clearProAnalysisForBoardChange()
        refreshBoardVisuals()
        saveState()
        toast("已悔棋：移除 ${GameState.colorName(removed.color)} ${Coord.name(removed.x, removed.y)}")
        if (state.history.isNotEmpty() && state.history.last().color != analyzeColor) scheduleLiveReview()
    }

    private fun confirmClearProBoard() {
        if (state.history.isEmpty() && proAnalyzeJob?.isActive != true) {
            toast("棋盘已经是空的")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("清空棋盘")
            .setMessage("将清空当前 ${state.history.size} 颗棋子并保留 ${state.cols}×${state.rows} 尺寸与分析方设置。是否继续？")
            .setPositiveButton("清空") { _, _ ->
                cancelProJobs()
                state.clear()
                state.toMove = analyzeColor
                clearProAnalysisForBoardChange(keepInstruction = true)
                refreshBoardVisuals()
                saveState()
                tvProResult.text = "棋盘已清空。自由录入黑白后点「开始分析」。"
                tvProResult.setTextColor(color(R.color.ink_soft))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun scheduleLiveReview() {
        liveReviewJob?.cancel()
        val history = state.stones()
        val index = history.lastIndex
        if (index < 0) return
        val move = history[index]
        if (move.color == analyzeColor) {
            tvProLive.text = "对手实时评价：最近一手为分析方（${GameState.colorName(move.color)}），仅在录入对方棋步后评价。"
            return
        }
        val requestVersion = state.version
        val cols = state.cols
        val rows = state.rows
        val label = "第 ${index + 1} 手 ${GameState.colorName(move.color)} ${Coord.name(move.x, move.y)}"
        tvProLive.text = "对手实时评价：正在重建 $label 落子前的局面并短搜索…"
        liveReviewJob = lifecycleScope.launch {
            try {
                val ready = EngineAssets.hasValidAssets(this@MainActivity)
                val review = MoveEvaluator(engine, ready).evaluate(
                    cols, rows, history, index,
                    budgetMs = 280L, allowEngine = ready && proAnalyzeJob?.isActive != true
                )
                if (requestVersion != state.version || !proMode || isFinishing) return@launch
                ProStore.liveReview = review
                ProStore.liveReviewLabel = label
                val basis = if (review.engineBestCoord != null) "引擎首选 ${review.engineBestCoord}" else "引擎未参与，仅棋型初筛"
                tvProLive.text = "对手实时评价 · $label：${review.grade} — ${review.summary}（$basis）"
            } catch (e: CancellationException) {
                // 新落子或离开页面时取消
            } catch (e: Exception) {
                if (requestVersion == state.version && proMode) {
                    tvProLive.text = "对手实时评价失败：${e.message ?: "未知错误"}"
                }
            }
        }
    }

    private fun startProAnalysis() {
        if (proAnalyzeJob?.isActive == true) {
            toast("AI 正在分析，请稍候或点「停止」")
            return
        }
        if (state.findWinLine() != null) {
            toast("棋局已经出现五连，已结束的局面不再推荐落点")
            return
        }
        if (state.isFull()) {
            toast("棋盘已满")
            return
        }
        if (!EngineAssets.hasValidAssets(this)) {
            tvProResult.text = "需要先准备 Rapfi 离线引擎资源（主力引擎）。点击右上角「引擎未下载」下载后再分析。"
            tvProResult.setTextColor(color(R.color.status_warn_text))
            showEnginePrompt()
            return
        }
        liveReviewJob?.cancel()
        proAnalyzeJob?.cancel()
        val requestVersion = state.version
        val requestColor = analyzeColor
        state.toMove = requestColor
        val stateCopy = state.copyState()
        val tier = proSettings.tier
        ProStore.clearAnalysisForBoardChange()
        boardView.setRecommendation(null)
        boardView.setCandidates(emptyList())
        boardView.setThreatMarks(emptyList(), emptyList())
        boardView.setWinLine(null)
        recommendation = null
        val requestId = ++proRequestId
        showProRunningUi(true)
        tvProResult.setTextColor(color(R.color.ink_soft))
        tvProResult.text = "[准备] ${tier.label}：${tier.targetHint}，Rapfi 主力 ${tier.rapfiPrimaryMs}ms / 最多 ${tier.maxDepth} 层"

        val job = lifecycleScope.launch {
            var latestPartial: ProAnalysisResult? = null
            try {
                val orchestrator = orchestratorFactory(this@MainActivity)
                val result = orchestrator.analyze(
                    state = stateCopy,
                    tier = tier,
                    onProgress = { p ->
                        runOnUiThread {
                            if (requestId != proRequestId || !proMode || isFinishing) return@runOnUiThread
                            tvProResult.text = "[${p.stage}] ${p.detail}"
                        }
                    },
                    onPartial = { partial ->
                        runOnUiThread {
                            if (requestId != proRequestId || !proMode || isFinishing) return@runOnUiThread
                            latestPartial = partial
                            applyProResult(partial, final = false)
                        }
                    }
                )
                if (requestId != proRequestId || state.version != requestVersion || !proMode || analyzeColor != requestColor) return@launch
                applyProResult(result, final = true)
                saveState()
            } catch (e: CancellationException) {
                if (requestId == proRequestId && proMode && !isFinishing) {
                    val partial = latestPartial
                    if (partial != null) {
                        val stopped = partial.copy(partial = true, cancelled = true)
                        ProStore.result = stopped
                        applyProResult(stopped, final = false)
                        tvProResult.text = "已停止分析，保留已完成的部分结果：\n" + proSummaryLine(stopped)
                        tvProResult.setTextColor(color(R.color.status_warn_text))
                    } else {
                        tvProResult.text = "已停止分析，尚未得到可用结果。"
                        tvProResult.setTextColor(color(R.color.ink_soft))
                    }
                }
            } catch (e: Exception) {
                if (requestId == proRequestId && !isFinishing) {
                    tvProResult.text = "分析失败：${e.message ?: "未知错误"}\n可检查 Rapfi 离线资源、降低档位或清空非法局面后重试。"
                    tvProResult.setTextColor(color(R.color.error))
                }
            } finally {
                if (requestId == proRequestId) {
                    proAnalyzeJob = null
                    showProRunningUi(false)
                    updateSummary()
                }
            }
        }
        if (job.isActive) proAnalyzeJob = job else if (proAnalyzeJob === job) proAnalyzeJob = null
        updateSummary()
    }

    private fun showProRunningUi(running: Boolean) {
        progressPro.visibility = if (running) View.VISIBLE else View.GONE
        btnProCancel.visibility = if (running) View.VISIBLE else View.GONE
        btnProAnalyze.text = if (running) "分析中…" else "开始分析"
        btnProAnalyze.alpha = if (running) 0.6f else 1f
    }

    private fun proSummaryLine(result: ProAnalysisResult): String {
        val sb = StringBuilder()
        val best = result.best
        if (best != null) {
            sb.append("首选 ${best.coord}（${best.sources.joinToString("、")}）")
            best.evalText?.let { sb.append(" 评分 $it") }
        } else {
            sb.append("未得到有效候选")
        }
        val others = result.candidates.filter { it.rank != 1 }.sortedBy { it.rank }.take(2)
        if (others.isNotEmpty()) sb.append("；备选 ").append(others.joinToString("、") { "${it.rank}.${it.coord}" })
        sb.append("\n${result.tier.label} · ${result.elapsedMsTotal}ms · ${result.advantageText}")
        return sb.toString()
    }

    private fun applyProResult(result: ProAnalysisResult, final: Boolean) {
        ProStore.result = result
        val best = result.best
        boardView.setCandidates(result.candidates)
        boardView.setThreatMarks(result.threats.mustBlock, result.threats.opponentOpenFourDanger)
        if (best != null && state.stoneAt(best.x, best.y) == GameState.EMPTY) {
            val rec = Recommendation(
                x = best.x, y = best.y, color = result.analyzingColor, strength = state.strength,
                elapsedMs = result.elapsedMsTotal, evalText = best.evalText,
                windowCount = 1, tiled = false, evalScore = best.score,
                depth = best.depth, nodes = best.nodes
            )
            recommendation = rec
            boardView.setRecommendation(rec)
        } else {
            recommendation = null
            boardView.setRecommendation(null)
        }
        boardView.invalidate()
        val head = when {
            result.cancelled -> "已停止（保留部分结果）"
            !final || result.partial -> "分析中（部分结果已更新）"
            else -> "分析完成"
        }
        tvProResult.text = "$head\n${proSummaryLine(result)}\n点「分析详情」查看引擎/语言模型意见、威胁与胜率估算。"
        tvProResult.setTextColor(color(if (final && !result.partial && !result.cancelled) R.color.accent_dark else R.color.ink_soft))
    }

    private fun enterProModeFromDialog() {
        cancelAnalysis()
        proMode = true
        proSettings.proMode = true
        analyzeColor = proSettings.analyzeColor
        entryColor = proSettings.entryColor
        state.toMove = analyzeColor
        recommendation = null
        MyProStoreReset()
        applyModeUi()
        refreshBoardVisuals()
        refreshProUi()
        saveState()
        tvProResult.text = if (state.history.isEmpty()) {
            "已进入专业分析模式：自由录入黑白（左上切换分析方/录入颜色），点「开始分析」。"
        } else {
            "已进入专业分析模式，保留当前 ${state.history.size} 手棋子。"
        }
        tvProResult.setTextColor(color(R.color.ink_soft))
    }

    private fun MyProStoreReset() {
        ProStore.clearAnalysisForBoardChange()
        boardView.setRecommendation(null)
        boardView.clearProOverlays()
        boardView.setWinLine(null)
    }

    private fun switchToProMode() {
        if (proMode) { toast("当前已是专业分析模式"); return }
        cancelAnalysis()
        proMode = true
        proSettings.proMode = true
        if (myColor != 0) {
            analyzeColor = if (state.history.isEmpty()) myColor else currentTurn()
        } else {
            analyzeColor = proSettings.analyzeColor
        }
        proSettings.analyzeColor = analyzeColor
        entryColor = state.history.lastOrNull()?.let { GameState.opponent(it.color) } ?: proSettings.entryColor
        proSettings.entryColor = entryColor
        state.toMove = analyzeColor
        recommendation = null
        MyProStoreReset()
        applyModeUi()
        refreshBoardVisuals()
        refreshProUi()
        saveState()
        tvProResult.text = if (state.history.isEmpty()) {
            "已切换到专业分析模式：自由录入黑白后点「开始分析」。"
        } else {
            "已保留当前 ${state.history.size} 手，可将分析方切为${GameState.colorName(analyzeColor)}后开始分析。"
        }
        tvProResult.setTextColor(color(R.color.ink_soft))
    }

    private fun requestSwitchToAuto() {
        if (!proMode) { toast("当前已是全自动代脑模式"); return }
        if (state.history.isEmpty()) {
            enterAutoMode()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("切回全自动代脑")
            .setMessage("全自动模式需要按黑白交替记录对方落子并让 AI 自动应手。切回会清空当前 ${state.history.size} 手棋局并重新选择执黑/执白，是否继续？")
            .setPositiveButton("清空并切换") { _, _ ->
                cancelProJobs()
                state.clear()
                ProStore.clearAnalysisForBoardChange()
                boardView.clearProOverlays()
                boardView.setRecommendation(null)
                boardView.setWinLine(null)
                enterAutoMode()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun enterAutoMode() {
        cancelAnalysis()
        cancelProJobs()
        proMode = false
        proSettings.proMode = false
        myColor = 0
        recommendation = null
        state.toMove = GameState.BLACK
        prefs.edit().remove(KEY_MY_COLOR).putString(KEY_STATE, state.serialize()).apply()
        MyProStoreReset()
        applyModeUi()
        refreshBoardVisuals()
        saveState()
        window.decorView.post { if (!isFinishing && !isDestroyed) showSideDialog(allowCancel = false) }
    }

    private fun syncStoreForPage() {
        val copy = state.copyState()
        copy.toMove = if (proMode) analyzeColor else if (myColor != 0) currentTurn() else copy.toMove
        ProStore.updateBoard(copy)
    }

    private fun openPage(cls: Class<*>) {
        if (!proMode) syncStoreForPage()
        try {
            pageLauncher.launch(Intent(this, cls))
        } catch (e: Exception) {
            toast("无法打开页面：${e.message ?: "未知错误"}")
        }
    }

    private fun consumePendingFocus() {
        val focus = ProStore.pendingFocus ?: return
        ProStore.pendingFocus = null
        boardView.focusOn(focus.first, focus.second, minZoom = 1.9f)
        toast("已定位到 ${Coord.name(focus.first, focus.second)}")
    }

    // ---------------------------------------------------------------- 工具

    private fun strengthButtonId(strength: Strength): Int = when (strength) {
        Strength.EASY -> R.id.btnStrengthEasy
        Strength.NORMAL -> R.id.btnStrengthNormal
        Strength.STRONG -> R.id.btnStrengthStrong
        Strength.STRONGEST -> R.id.btnStrengthStrongest
    }

    private fun strengthFromButtonId(id: Int): Strength = when (id) {
        R.id.btnStrengthEasy -> Strength.EASY
        R.id.btnStrengthNormal -> Strength.NORMAL
        R.id.btnStrengthStrong -> Strength.STRONG
        else -> Strength.STRONGEST
    }

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.2f MB", bytes / 1048576.0)

    companion object {
        private const val KEY_STATE = "game_state"
        private const val KEY_MY_COLOR = "my_color"

        /** JVM 集成测试可替换为指向宿主/模拟引擎的实例；正式运行始终使用 nativeLibraryDir/librapfi.so。 */
        internal var engineFactory: (Context) -> GomokuEngine = { RapfiEngine(it) }

        /** v2 专业分析编排器工厂；测试可替换，正式运行创建 Rapfi + PentaZen + blupig。 */
        internal var orchestratorFactory: (Context) -> ProAnalysisOrchestrator = { ProAnalysisOrchestrator.create(it) }
    }
}
