package com.papergomoku.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.papergomoku.R
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.MoveReview
import com.papergomoku.model.ReviewReport
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import com.papergomoku.ui.InsightUi.addFull
import com.papergomoku.ui.InsightUi.applySystemInsets
import com.papergomoku.ui.InsightUi.button
import com.papergomoku.ui.InsightUi.card
import com.papergomoku.ui.InsightUi.col
import com.papergomoku.ui.InsightUi.dp
import com.papergomoku.ui.InsightUi.header
import com.papergomoku.ui.InsightUi.label
import com.papergomoku.ui.InsightUi.screenRoot
import com.papergomoku.ui.InsightUi.scroll
import com.papergomoku.ui.InsightUi.sectionTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 完整复盘页：逐手重建当时局面评价（引擎 + 棋型），汇总双方表现、关键失误/错失胜机/转折点与建议。 */
class ReviewActivity : AppCompatActivity() {
    private lateinit var scroll: ScrollView
    private lateinit var contentBox: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var btnRun: TextView
    private lateinit var btnCancel: TextView
    private lateinit var btnAnalysis: TextView
    private var job: Job? = null
    private var requestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = screenRoot()
        root.addView(header(
            "整盘复盘",
            "按录入顺序逐手重建「这一手落下之前」的历史局面再评价，不复用最终棋盘位置。主评价来自真实 Rapfi 短搜索 + 确定性棋型；本地模型只负责复盘叙述，数字与坐标受约束。"
        ))
        val statusCard = card()
        tvStatus = label("准备就绪", R.color.ink_soft, 13f)
        statusCard.addView(tvStatus)
        root.addView(statusCard)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRun = button("开始逐步复盘", primary = true)
        btnCancel = button("停止", danger = true)
        btnCancel.visibility = View.GONE
        btnAnalysis = button("去战局分析")
        actions.addView(btnRun, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
        actions.addView(btnCancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f).apply { marginStart = dp(6) })
        actions.addView(btnAnalysis, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        root.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        contentBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(contentBox)

        scroll = scroll(root)
        setContentView(scroll)
        applySystemInsets(scroll)

        btnRun.setOnClickListener { startReview() }
        btnCancel.setOnClickListener {
            if (job?.isActive == true) {
                tvStatus.text = "正在停止复盘…"
                job?.cancel()
            }
        }
        btnAnalysis.setOnClickListener { startActivity(android.content.Intent(this, AnalysisActivity::class.java)) }
        render()
        val state = ProStore.state()
        if (ProStore.review == null && state != null && state.history.isNotEmpty() && job?.isActive != true) {
            window.decorView.post { if (!isFinishing) startReview() }
        } else if (state == null || state.history.isEmpty()) {
            tvStatus.text = "当前棋盘还没有棋子，无法复盘。请先返回主界面录入棋局。"
        }
    }

    override fun onDestroy() {
        requestId++
        job?.cancel()
        super.onDestroy()
    }

    private fun startReview() {
        if (job?.isActive == true) return
        val state = ProStore.state()
        if (state == null || state.history.isEmpty()) {
            tvStatus.text = "当前棋盘还没有棋子，无法复盘。"
            return
        }
        val id = ++requestId
        btnCancel.visibility = View.VISIBLE
        btnRun.alpha = 0.6f
        tvStatus.text = "准备复盘 ${state.history.size} 手…"
        val ready = EngineAssets.hasValidAssets(this)
        val evaluator = MoveEvaluator(RapfiEngine(this), ready)
        val service = ReviewService(
            evaluator = evaluator,
            llmRunner = LlamaCli(this),
            modelManager = ModelDownloadManager(this),
            settings = ProSettings(this),
            snapshotProvider = { SystemMonitor.snapshot(this) }
        )
        val copy = state.copyState()
        job = lifecycleScope.launch {
            try {
                val report = service.generate(
                    state = copy,
                    onProgress = { current, total, msg ->
                        runOnUiThread { if (id == requestId) tvStatus.text = "($current/$total) $msg" }
                    },
                    allowLlm = true
                )
                if (id != requestId) return@launch
                ProStore.review = report
                tvStatus.text = "复盘完成：共 ${report.totalMoves} 手；${if (report.engineUsed) "逐手重建历史局面并调用 Rapfi" else "引擎未参与，仅棋型初筛（可信度低）"}"
                render()
            } catch (e: CancellationException) {
                if (id == requestId) tvStatus.text = "已停止复盘。"
            } catch (e: Exception) {
                if (id == requestId) tvStatus.text = "复盘失败：${e.message ?: "未知错误"}"
            } finally {
                if (id == requestId) {
                    job = null
                    btnCancel.visibility = View.GONE
                    btnRun.alpha = 1f
                }
            }
        }
    }

    private fun render() {
        contentBox.removeAllViews()
        val report = ProStore.review
        if (report == null) {
            val c = card()
            c.addView(label("还没有复盘报告", R.color.ink, 14f, true))
            c.addView(label("点上方「开始逐步复盘」会依次重建每一手之前的局面并评价；手数较多时可能需要一些时间。", R.color.ink_soft, 13f))
            contentBox.addView(c)
            return
        }
        renderReport(report)
    }

    private fun renderReport(r: ReviewReport) {
        val overview = card()
        overview.addView(label("复盘总览", R.color.accent_dark, 14f, true))
        overview.addView(label("棋盘 ${r.cols}×${r.rows} · 共 ${r.totalMoves} 手 · ${if (r.engineUsed) "引擎参与逐手评价" else "仅棋型初筛（低可信度）"}", R.color.ink_soft, 12f))
        overview.addView(label(r.overall, R.color.ink, 13f))
        overview.addView(label("\n黑方表现\n${r.blackSummary}", R.color.ink, 13f))
        overview.addView(label("\n白方表现\n${r.whiteSummary}", R.color.ink, 13f))
        overview.addView(label("\n对手综合评价（仅评价实际走法，不断言是否使用 AI）\n${r.opponentAssessment}", R.color.ink_soft, 12f))
        overview.addView(label("\n战术与终局棋型\n${r.tacticsSummary}", R.color.ink_soft, 12f))
        overview.addView(label("\n改进建议\n${r.suggestions}", R.color.ink, 13f))
        overview.addView(label("\n数据口径：高质量棋步占比 = 与 Rapfi 首选一致或达到战术好棋的比例；不是精确评分，也不等同于真人段位。单步评价未量化精确评分损失。", R.color.ink_faint, 11f))
        contentBox.addView(overview)

        val narrative = r.llmNarrative
        if (!narrative.isNullOrBlank()) {
            val c = card()
            c.addView(label("教练式整盘总结", R.color.accent_dark, 14f, true))
            c.addView(label(narrative, R.color.ink, 13f))
            c.addView(label("生成方式：${r.generatedBy}", R.color.ink_faint, 11f))
            contentBox.addView(c)
        }

        contentBox.addView(sectionTitle("关键转折与失误（点击定位到棋盘）"))
        if (r.turningPoints.isEmpty()) {
            contentBox.addView(label("未识别到明显的严重失误/错失胜机。", R.color.ink_soft, 13f))
        } else {
            for (m in r.turningPoints) contentBox.addView(moveCard(m, highlight = true))
        }

        if (r.bestMoves.isNotEmpty()) {
            contentBox.addView(sectionTitle("高光棋步"))
            for (m in r.bestMoves) contentBox.addView(moveCard(m, highlight = false, compact = true))
        }

        contentBox.addView(sectionTitle("逐手评价（共 ${r.moves.size} 手）"))
        for (m in r.moves) contentBox.addView(moveCard(m, highlight = false, compact = true))
    }

    private fun moveCard(m: MoveReview, highlight: Boolean, compact: Boolean = false): LinearLayout {
        val gradeColor = when {
            m.grade.startsWith("错失") || m.grade.startsWith("严重失误") -> R.color.danger
            m.grade.startsWith("失误") || m.grade.startsWith("可疑") -> R.color.status_warn_text
            m.grade.startsWith("最佳") || m.grade.startsWith("极佳") || m.grade.startsWith("制胜") -> R.color.success
            m.grade.startsWith("优秀") || m.grade.startsWith("好棋") -> R.color.accent_dark
            else -> R.color.ink_soft
        }
        val card = card(if (highlight) R.color.status_warn_bg else R.color.card_bg, if (highlight) R.color.status_warn_text else R.color.card_border)
        card.isClickable = true
        card.isFocusable = true
        card.addView(label("第 ${m.index + 1} 手 · ${GameState.colorName(m.moverColor)} ${m.coord} · ${m.grade}", gradeColor, if (highlight) 14f else 13f, true))
        card.addView(label(m.summary, R.color.ink, if (compact) 12f else 13f))
        val best = m.engineBestCoord
        val eval = m.evalText
        if (best != null || eval != null) {
            card.addView(label("Rapfi 在重建局面下的首选：${best ?: "—"}" + (eval?.let { " · 评分 $it" } ?: ""), R.color.ink_soft, 11f))
        }
        if (!compact && m.note.isNotBlank()) card.addView(label(m.note, R.color.ink_faint, 11f))
        card.addView(label("点击定位 ${m.coord} →", R.color.accent_dark, 11f, true))
        card.setOnClickListener {
            ProStore.pendingFocus = m.x to m.y
            setResult(RESULT_OK)
            finish()
        }
        return card
    }
}