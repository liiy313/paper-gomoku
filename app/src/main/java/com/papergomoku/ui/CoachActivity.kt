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
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.service.CoachService
import com.papergomoku.service.ProStore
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

/** AI 教练页：基于真实分析结果生成「为什么推荐/为什么别处不是首选/威胁/反击/改进」讲解。 */
class CoachActivity : AppCompatActivity() {
    private lateinit var scroll: ScrollView
    private lateinit var tvStatus: TextView
    private lateinit var tvReport: TextView
    private lateinit var tvMeta: TextView
    private lateinit var tvFacts: TextView
    private lateinit var btnGenerate: TextView
    private lateinit var btnCancel: TextView
    private lateinit var btnAnalyze: TextView
    private var job: Job? = null
    private var requestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = screenRoot()
        root.addView(header(
            "AI 教练",
            "基于当前真实分析结果生成战术讲解。Qwen2.5-1.5B 已下载、档位/资源允许时在本机 CPU 实际推理；否则自动退回基于真实数据的规则化讲解。"
        ))
        val statusCard = card()
        tvStatus = label("准备就绪", R.color.ink_soft, 13f)
        statusCard.addView(tvStatus)
        root.addView(statusCard)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnGenerate = button("生成教练讲解", primary = true)
        btnCancel = button("停止", danger = true)
        btnCancel.visibility = View.GONE
        btnAnalyze = button("去战局分析")
        actions.addView(btnGenerate, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        actions.addView(btnCancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply { marginStart = dp(6) })
        actions.addView(btnAnalyze, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        root.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        root.addView(sectionTitle("当前分析结果摘要（真实数据）"))
        val factsCard = card()
        tvFacts = label("", R.color.ink_soft, 12f)
        factsCard.addView(tvFacts)
        root.addView(factsCard)

        root.addView(sectionTitle("教练报告"))
        val reportCard = card()
        tvReport = label("", R.color.ink, 14f)
        tvReport.setLineSpacing(dp(3).toFloat(), 1f)
        reportCard.addView(tvReport)
        tvMeta = label("", R.color.ink_faint, 11f)
        reportCard.addView(tvMeta)
        root.addView(reportCard)

        scroll = scroll(root)
        setContentView(scroll)
        applySystemInsets(scroll)

        btnGenerate.setOnClickListener { generate(force = true) }
        btnCancel.setOnClickListener {
            if (job?.isActive == true) {
                tvStatus.text = "正在停止本地模型推理…"
                job?.cancel()
            }
        }
        btnAnalyze.setOnClickListener { startActivity(android.content.Intent(this, AnalysisActivity::class.java)) }
        renderFacts()
        renderReport()
        if (ProStore.result != null && ProStore.coach == null) {
            window.decorView.post { if (!isFinishing) generate(force = false) }
        } else if (ProStore.result == null) {
            tvStatus.text = "尚无分析结果：请先到「AI 战局分析」或在主界面专业模式完成一次分析。"
        }
    }

    override fun onResume() {
        super.onResume()
        if (job?.isActive != true) {
            renderFacts()
            renderReport()
        }
    }

    override fun onDestroy() {
        requestId++
        job?.cancel()
        super.onDestroy()
    }

    private fun renderFacts() {
        val r = ProStore.result
        if (r == null) {
            tvFacts.text = "暂无。请先完成一次专业分析。"
            return
        }
        val sb = StringBuilder()
        sb.append("棋盘 ${r.cols}×${r.rows} · 分析${com.papergomoku.model.GameState.colorName(r.analyzingColor)} · 档位 ${r.tier.label}\n")
        for (c in r.candidates.sortedBy { it.rank }) {
            sb.append("#${c.rank} ${c.coord}（${c.sources.joinToString("、")}）")
            c.evalText?.let { sb.append(" 评分 $it") }
            sb.append("\n")
        }
        sb.append("引擎：").append(r.engineOpinions.joinToString("；") { op ->
            if (op.available && op.coord != null) "${op.engineName} ${op.coord}" else "${op.engineName} 跳过/不可用"
        }).append("\n")
        sb.append("威胁：黑方 ").append(r.threats.black.threats.take(3).joinToString("；") { it.description }.ifEmpty { "无明显棋型" })
        sb.append("；白方 ").append(r.threats.white.threats.take(3).joinToString("；") { it.description }.ifEmpty { "无明显棋型" }).append("\n")
        if (r.threats.mustBlock.isNotEmpty()) {
            sb.append("必须防守：").append(r.threats.mustBlock.joinToString("、") { com.papergomoku.model.Coord.name(it.first, it.second) }).append("\n")
        }
        r.winRate?.let { sb.append("胜率区间：${it.shortText()}\n") }
        tvFacts.text = sb.toString().trim()
    }

    private fun renderReport() {
        val coach = ProStore.coach
        if (coach == null) {
            tvReport.text = if (ProStore.result == null) "还没有可讲解的分析结果。" else "点「生成教练讲解」开始（若本地模型已就绪且资源允许会实际推理，否则规则化回退）。"
            tvMeta.text = ""
        } else {
            tvReport.text = coach.text
            tvMeta.text = "生成方式：${coach.generatedBy}\n时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(coach.createdAt))}\n说明：语言模型只参考结构化真实数据，输出中的越界坐标/百分比/指标会被数据约束器替换。"
        }
    }

    private fun generate(force: Boolean) {
        val result = ProStore.result
        val state = ProStore.state()
        if (result == null || state == null) {
            tvStatus.text = "还没有分析结果：请先到「AI 战局分析」或在主界面专业模式点「开始分析」。"
            return
        }
        if (job?.isActive == true) return
        if (!force && ProStore.coach != null) return
        requestId++
        val id = requestId
        btnCancel.visibility = View.VISIBLE
        btnGenerate.alpha = 0.6f
        tvStatus.text = "正在组织战术讲解…"
        val service = CoachService(
            LlamaCli(this),
            ModelDownloadManager(this),
            ProSettings(this),
            { SystemMonitor.snapshot(this) }
        )
        job = lifecycleScope.launch {
            try {
                val report = service.generate(state.copyState(), result) { msg ->
                    runOnUiThread { if (id == requestId) tvStatus.text = msg }
                }
                if (id != requestId) return@launch
                ProStore.coach = report
                tvStatus.text = "教练报告已生成：${report.generatedBy}"
                renderReport()
            } catch (e: CancellationException) {
                if (id == requestId) tvStatus.text = "已停止教练讲解。"
            } catch (e: Exception) {
                if (id == requestId) tvStatus.text = "教练讲解生成失败：${e.message ?: "未知错误"}"
            } finally {
                if (id == requestId) {
                    job = null
                    btnCancel.visibility = View.GONE
                    btnGenerate.alpha = 1f
                }
            }
        }
    }
}