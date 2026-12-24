package com.papergomoku.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.papergomoku.R
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.ProProgress
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.Coord
import com.papergomoku.model.EngineOpinion
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.ThreatKind
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.ui.InsightUi.addFull
import com.papergomoku.ui.InsightUi.addRow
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 独立「AI 战局分析」页：展示真实引擎/本地语言模型意见、三候选、胜率区间（未校准标注）、威胁与对手实时评价。 */
class AnalysisActivity : AppCompatActivity() {
    private lateinit var scroll: ScrollView
    private lateinit var contentBox: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var btnRun: TextView
    private lateinit var btnCancel: TextView
    private var job: Job? = null
    private var requestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = screenRoot()
        root.addView(header(
            "AI 战局分析",
            "独立分析页：只呈现真实引擎输出与本地模型意见；胜率未完成校准，默认标为低可信度估算。点候选卡片可回到棋盘放大定位。"
        ))
        val statusCard = card()
        tvStatus = label("准备就绪", R.color.ink_soft, 13f)
        statusCard.addView(tvStatus)
        root.addView(statusCard)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRun = button("开始分析", primary = true)
        btnCancel = button("停止", danger = true)
        btnCancel.visibility = View.GONE
        val btnCoach = button("AI 教练")
        val btnReview = button("整盘复盘")
        row.addView(btnRun, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(btnCancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply { marginStart = dp(6) })
        row.addView(btnCoach, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        row.addView(btnReview, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        (row.getChildAt(1).layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        contentBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(contentBox)

        scroll = scroll(root)
        setContentView(scroll)
        applySystemInsets(scroll)

        btnRun.setOnClickListener { runAnalysis() }
        btnCancel.setOnClickListener {
            if (job?.isActive == true) {
                tvStatus.text = "正在停止，保留已完成的部分结果…"
                job?.cancel()
            }
        }
        btnCoach.setOnClickListener { startActivity(android.content.Intent(this, CoachActivity::class.java)) }
        btnReview.setOnClickListener { startActivity(android.content.Intent(this, ReviewActivity::class.java)) }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (job?.isActive != true) render()
    }

    override fun onDestroy() {
        requestId++
        job?.cancel()
        super.onDestroy()
    }

    private fun runAnalysis() {
        if (job?.isActive == true) return
        val state = ProStore.state() ?: GameState()
        if (state.findWinLine() != null) {
            tvStatus.text = "棋局已经出现五连，不再分析推荐落点。请回到棋盘悔棋或新开一局。"
            return
        }
        if (!EngineAssets.hasValidAssets(this)) {
            tvStatus.text = "Rapfi 离线资源尚未下载/校验，无法运行主力引擎分析。请回到主界面点右上角引擎状态下载。"
            return
        }
        val tier = ProSettings(this).tier
        val copy = state.copyState()
        val id = ++requestId
        job?.cancel()
        btnCancel.visibility = View.VISIBLE
        btnRun.alpha = 0.6f
        tvStatus.text = "准备分析 ${copy.cols}×${copy.rows} · ${GameState.colorName(copy.toMove)} · ${tier.label}…"
        val orchestrator = ProAnalysisOrchestrator.create(this)
        var latestPartial: ProAnalysisResult? = null
        job = lifecycleScope.launch {
            try {
                val result = orchestrator.analyze(
                    state = copy,
                    tier = tier,
                    onProgress = { p: ProProgress ->
                        runOnUiThread { if (id == requestId) tvStatus.text = "[${p.stage}] ${p.detail}（${p.step}/${p.totalSteps}）" }
                    },
                    onPartial = { partial ->
                        runOnUiThread {
                            if (id == requestId) {
                                latestPartial = partial
                                ProStore.result = partial
                                render()
                            }
                        }
                    }
                )
                if (id != requestId) return@launch
                ProStore.result = result
                tvStatus.text = "分析完成：${result.tier.label} · ${result.elapsedMsTotal}ms"
                render()
            } catch (e: CancellationException) {
                if (id == requestId) {
                    val p = latestPartial
                    if (p != null) {
                        val stopped = p.copy(partial = true, cancelled = true)
                        ProStore.result = stopped
                        tvStatus.text = "已停止：保留已完成的部分结果"
                    } else {
                        tvStatus.text = "已停止：尚未得到结果"
                    }
                    render()
                }
            } catch (e: Exception) {
                if (id == requestId) tvStatus.text = "分析失败：${e.message ?: "未知错误"}"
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
        val state = ProStore.state()
        val result = ProStore.result
        if (state == null) {
            contentBox.addView(label("还没有棋局数据，请先返回主界面录入棋子。", R.color.ink_soft, 13f))
            return
        }
        if (result == null) {
            val c = card()
            c.addView(label("尚未生成专业分析", R.color.ink, 14f, true))
            c.addView(label(
                "当前棋盘 ${state.cols}×${state.rows}，已录入 ${state.history.size} 手。" +
                    "点上方「开始分析」将调用 Rapfi 主力引擎与兼容的 PentaZen / blupig 验证引擎（按当前档位）。",
                R.color.ink_soft, 13f
            ))
            contentBox.addView(c)
        } else {
            renderResult(result, state)
        }
        // 对手实时评价始终显示（可能来自主界面最近一次录入）
        val live = ProStore.liveReview
        val liveCard = card()
        liveCard.addView(label("对手实时评价", R.color.accent_dark, 14f, true))
        if (live == null) {
            liveCard.addView(label("暂无：在主界面专业模式录入对方棋子后，会自动重建落子前局面并给出短评价。", R.color.ink_soft, 12f))
        } else {
            val title = ProStore.liveReviewLabel.ifBlank { "第 ${live.index + 1} 手 ${GameState.colorName(live.moverColor)} ${live.coord}" }
            liveCard.addView(label("$title · 评价：${live.grade}", R.color.ink, 13f, true))
            liveCard.addView(label(live.summary, R.color.ink_soft, 12f))
            liveCard.addView(label("引擎参考：${live.engineBestCoord ?: "未参与"}；${live.note}", R.color.ink_faint, 11f))
        }
        contentBox.addView(liveCard)
    }

    private fun renderResult(r: ProAnalysisResult, state: GameState) {
        if (r.partial || r.cancelled) {
            val banner = card(R.color.status_warn_bg, R.color.status_warn_bg)
            banner.addView(label(
                if (r.cancelled) "已取消分析：以下为停止前已完成的部分结果，可能不完整。"
                else "部分结果：后台仍在继续深搜，最终结果可能更新。",
                R.color.status_warn_text, 12f, true
            ))
            contentBox.addView(banner)
        }

        // 概览
        val overview = card()
        overview.addView(label("分析概览", R.color.accent_dark, 14f, true))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(r.createdAt))
        overview.addView(label(
            "棋盘 ${r.cols}×${r.rows} · 分析方 ${GameState.colorName(r.analyzingColor)} · 已录入 ${state.history.size} 手\n" +
                "档位 ${r.tier.label}（${r.tier.targetHint}） · 用时 ${r.elapsedMsTotal}ms · $time\n" +
                "局势倾向：${r.advantageText}" + (r.evalText?.let { "（Rapfi 评分 $it）" } ?: ""),
            R.color.ink, 13f
        ))
        if (r.resourceNote.isNotBlank()) overview.addView(label("资源状态：${r.resourceNote}", R.color.ink_faint, 11f))
        overview.addView(label("引擎关系：${r.divergenceNote}", R.color.ink_soft, 12f))
        if (r.verificationNotes.isNotEmpty()) {
            overview.addView(label("复核记录：${r.verificationNotes.joinToString("；")}", R.color.ink_faint, 11f))
        }
        if (r.stageNotes.isNotEmpty()) {
            overview.addView(label("阶段记录：${r.stageNotes.joinToString("；")}", R.color.ink_faint, 11f))
        }
        contentBox.addView(overview)

        // 三候选
        contentBox.addView(sectionTitle("推荐候选（最多 3 个，点击回棋盘定位）"))
        val candidates = r.candidates.sortedBy { it.rank }
        if (candidates.isEmpty()) {
            contentBox.addView(label("当前没有合法候选点。", R.color.ink_soft, 13f))
        } else {
            for (c in candidates) contentBox.addView(candidateCard(c))
        }

        // 胜率
        val w = r.winRate
        val winCard = card()
        winCard.addView(label("胜率估算", R.color.accent_dark, 14f, true))
        if (w == null) {
            winCard.addView(label("暂无可用胜率估算：没有解析到 Rapfi 评分，或局面不满足估算条件；不猜测数值。", R.color.ink_soft, 12f))
        } else {
            winCard.addView(label(
                if (w.calibrated) "已校准 · ${w.confidence}" else "未校准估算 · 低可信度",
                if (w.calibrated) R.color.success else R.color.status_warn_text, 12f, true
            ))
            winCard.addView(label("黑方 ${w.blackLow}%–${w.blackHigh}% · 白方 ${w.whiteLow}%–${w.whiteHigh}%", R.color.ink, 15f, true))
            val lead = when (w.leader) {
                GameState.BLACK -> "黑方倾向"
                GameState.WHITE -> "白方倾向"
                else -> "接近均势/倾向不明"
            }
            winCard.addView(label("倾向：$lead\n依据：${w.basis}\n重要：当前版本未完成目标机型与各棋盘尺寸的自对弈校准，该区间不是精确胜率，也不应作为投注或正式比赛依据。", R.color.ink_soft, 12f))
        }
        winCard.addView(label("平局概率：未单独估算（自由规则仅在满盘时判和；当前缺少校准时明确留空，不伪造百分比）。", R.color.ink_faint, 11f))
        contentBox.addView(winCard)

        // 威胁
        val threatCard = card()
        threatCard.addView(label("威胁识别（确定性棋型扫描，非专业引擎评分）", R.color.accent_dark, 14f, true))
        threatCard.addView(label("黑方：${r.threats.black.threats.take(8).joinToString("；") { it.description }.ifEmpty { "暂未扫描到明显棋型" }}", R.color.ink_soft, 12f))
        threatCard.addView(label("白方：${r.threats.white.threats.take(8).joinToString("；") { it.description }.ifEmpty { "暂未扫描到明显棋型" }}", R.color.ink_soft, 12f))
        threatCard.addView(label(
            "分析方必须封堵的成五点：${r.threats.mustBlock.joinToString("、") { Coord.name(it.first, it.second) }.ifEmpty { "无" }}",
            if (r.threats.mustBlock.isEmpty()) R.color.ink_soft else R.color.danger, 12f, r.threats.mustBlock.isNotEmpty()
        ))
        threatCard.addView(label(
            "对手下一手可成活四的危险点：${r.threats.opponentOpenFourDanger.joinToString("、") { Coord.name(it.first, it.second) }.ifEmpty { "无" }}",
            R.color.ink_soft, 12f
        ))
        contentBox.addView(threatCard)

        // AI 战术顾问 / 危险预警
        contentBox.addView(buildTacticalAdvisorCard(r))
        // 双方表现（当前盘面快速统计）
        contentBox.addView(buildSidesPerformanceCard(r, state))

        // 引擎意见
        contentBox.addView(sectionTitle("三引擎意见与真实指标"))
        for (op in r.engineOpinions) contentBox.addView(engineCard(op))

        // 语言模型意见
        contentBox.addView(sectionTitle("本地语言模型意见（经过坐标/百分比/指标约束清洗）"))
        val llmList = r.llmOpinions
        if (llmList.isEmpty()) {
            val c = card()
            c.addView(label("本档位未启用语言模型。Instant / Standard 只做纯引擎分析；High 启用主力 Qwen2.5；Extra High / Ultra Max 依次启用 Qwen2.5 → DeepSeek-R1 审查 → MiniCPM4 补充。", R.color.ink_soft, 12f))
            contentBox.addView(c)
        } else {
            for (o in llmList) contentBox.addView(llmCard(o))
        }
    }

    private fun buildTacticalAdvisorCard(r: ProAnalysisResult): LinearLayout {
        val c = card()
        c.addView(label("AI 战术顾问 · 危险预警", R.color.accent_dark, 14f, true))
        val mine = r.threats.side(r.analyzingColor)
        val opp = r.threats.side(GameState.opponent(r.analyzingColor))
        val oppName = GameState.colorName(opp.color)
        fun fmt(points: List<Pair<Int, Int>>, limit: Int = 5): String =
            points.take(limit).joinToString("、") { Coord.name(it.first, it.second) }.ifEmpty { "无" }
        c.addView(label(
            "进攻机会：立即成五点 ${fmt(mine.immediateWinPoints)}；可形成活四的点 ${fmt(mine.openFourCreationPoints)}；可形成活三的点 ${fmt(mine.openThreeCreationPoints)}。",
            R.color.ink, 12f
        ))
        c.addView(label(
            "对手弱点/必须应对：$oppName 下一手直接成五点 ${fmt(opp.immediateWinPoints)}；$oppName 可形成活四的危险点 ${fmt(opp.openFourCreationPoints)}。",
            if (opp.immediateWinPoints.isEmpty()) R.color.ink_soft else R.color.danger,
            12f,
            opp.immediateWinPoints.isNotEmpty()
        ))
        val best = r.candidates.firstOrNull()
        c.addView(label(
            "首选战术：${if (best != null) "${best.coord} — ${best.explanation}" else "当前无可用候选点"}",
            R.color.ink, 13f, true
        ))
        val warning = when {
            r.threats.mustBlock.isNotEmpty() -> "高危：必须优先封堵 ${fmt(r.threats.mustBlock)}，否则对手下一手直接成五。"
            r.threats.opponentOpenFourDanger.isNotEmpty() -> "警戒：对手可在 ${fmt(r.threats.opponentOpenFourDanger)} 形成活四，应提前限制或制造更快反攻。"
            else -> "当前未扫描到对手立即成五或下一手活四级别威胁；仍应以真实引擎候选为主并按搜索深度保留不确定性。"
        }
        c.addView(label("危险预警：$warning", if (r.threats.mustBlock.isEmpty() && r.threats.opponentOpenFourDanger.isEmpty()) R.color.ink_soft else R.color.status_warn_text, 12f, true))
        c.addView(label(
            "战术陷阱说明：当前只做确定性棋型扫描与真实引擎搜索，不对未穷举的路线宣称「必胜陷阱」；候选中的冲四/双三/双四均需能由棋盘棋型或引擎输出复核。",
            R.color.ink_faint, 11f
        ))
        return c
    }

    private fun buildSidesPerformanceCard(r: ProAnalysisResult, state: GameState): LinearLayout {
        val c = card()
        c.addView(label("双方表现（逐步重建历史局面的快速统计）", R.color.accent_dark, 14f, true))
        if (state.history.isEmpty()) {
            c.addView(label("尚未录入棋子，无法统计双方表现。", R.color.ink_soft, 12f))
            return c
        }
        val strongKinds = setOf(
            ThreatKind.FIVE, ThreatKind.OPEN_FOUR, ThreatKind.FOUR,
            ThreatKind.DOUBLE_THREE, ThreatKind.DOUBLE_FOUR, ThreatKind.FOUR_THREE
        )
        val moves = intArrayOf(0, 0)
        val strong = intArrayOf(0, 0)
        val openThree = intArrayOf(0, 0)
        val defense = intArrayOf(0, 0)
        val history = state.history
        for (i in history.indices) {
            val m = history[i]
            val idx = if (m.color == GameState.BLACK) 0 else 1
            val prior = history.subList(0, i)
            moves[idx]++
            val kind = ThreatDetector.classifyPlacement(state.cols, state.rows, prior, m.x, m.y, m.color).kind
            if (kind in strongKinds) strong[idx]++
            if (kind == ThreatKind.OPEN_THREE) openThree[idx]++
            val oppKind = ThreatDetector.classifyPlacement(state.cols, state.rows, prior, m.x, m.y, GameState.opponent(m.color)).kind
            if (oppKind == ThreatKind.FIVE) defense[idx]++
        }
        c.addView(label(
            "黑方：${moves[0]} 手 · 强威胁 ${strong[0]} 次（冲四/活四/双三/双四/成五）· 活三 ${openThree[0]} 次 · 关键防守 ${defense[0]} 次\n" +
                "白方：${moves[1]} 手 · 强威胁 ${strong[1]} 次（冲四/活四/双三/双四/成五）· 活三 ${openThree[1]} 次 · 关键防守 ${defense[1]} 次",
            R.color.ink, 12f
        ))
        val live = ProStore.liveReview
        c.addView(label(
            "最近一手评价：${if (live == null) "暂无（录入后会按落子前局面自动评价）" else "${live.coord} ${GameState.colorName(live.moverColor)} · ${live.grade} — ${live.summary}"}",
            R.color.ink_soft, 12f
        ))
        c.addView(label(
            "说明：以上是逐步重建历史局面后的确定性棋型统计，不是段位或棋力评分；完整逐手等级、失误、错失胜机、进攻/防守表现请进入「整盘复盘」。",
            R.color.ink_faint, 11f
        ))
        return c
    }

    private fun candidateCard(c: CandidateInfo): LinearLayout {
        val card = card()
        card.isClickable = true
        card.isFocusable = true
        val colorRes = when (c.rank) {
            1 -> R.color.gold
            2 -> R.color.cyan
            else -> R.color.violet
        }
        card.addView(label("#${c.rank}  ${c.coord}  ·  ${c.sources.joinToString("、")}", colorRes, 17f, true))
        val metrics = buildString {
            c.evalText?.let { append("评分 $it · ") }
            c.depth?.let { append("深度 $it · ") }
            c.nodes?.let { append("节点 $it · ") }
            append(if (c.fromEngine) "来自真实引擎输出" else "非引擎：确定性棋型补位")
        }
        card.addView(label(metrics, R.color.ink_faint, 11f))
        card.addView(label(c.explanation, R.color.ink, 13f))
        card.addView(label("点击在棋盘定位 ${c.coord} →", R.color.accent_dark, 12f, true))
        card.setOnClickListener {
            ProStore.pendingFocus = c.x to c.y
            setResult(RESULT_OK)
            finish()
        }
        return card
    }

    private fun engineCard(op: EngineOpinion): LinearLayout {
        val card = card()
        val titleColor = if (op.available && op.coord != null) R.color.ink else R.color.ink_soft
        card.addView(label("${op.engineName} ${op.engineVersion} · ${op.role}", titleColor, 13f, true))
        val body = when {
            !op.compatible -> "不兼容/跳过：${op.note.ifBlank { "不适用于当前棋盘或局面" }}"
            !op.available -> "不可用/失败：${op.note.ifBlank { "未提供有效结果" }}"
            op.coord == null -> "无有效落点：${op.note}"
            else -> buildString {
                append("首选 ${op.coord}")
                op.evalText?.let { append(" · 评分 $it") }
                op.depth?.let { append(" · 深度 $it") }
                op.nodes?.let { append(" · 节点 $it") }
                op.speed?.let { append(" · 速度 $it 节点/秒") }
                op.elapsedMs?.let { append(" · 耗时 ${it}ms") }
                if (op.note.isNotBlank()) append("\n${op.note}")
            }
        }
        card.addView(label(body, R.color.ink_soft, 12f))
        return card
    }

    private fun llmCard(o: LlmOpinion): LinearLayout {
        val card = card()
        card.addView(label("${o.role} · ${o.modelName}", R.color.accent_dark, 13f, true))
        if (!o.available) {
            card.addView(label("未参与：${o.error ?: "模型未下载/已禁用/资源不足"}", R.color.ink_soft, 12f))
            return card
        }
        val meta = buildString {
            o.elapsedMs?.let { append("耗时 ${it}ms") }
            o.tokensPerSec?.let { append(" · ${String.format(Locale.US, "%.1f", it)} tokens/s") }
            append(" · 本机 CPU llama.cpp 实际推理")
        }
        card.addView(label(meta, R.color.ink_faint, 11f))
        card.addView(label(o.text.ifBlank { "（模型输出为空）" }, R.color.ink, 13f))
        if (o.warnings.isNotEmpty()) {
            card.addView(label("⚠ 数据约束器替换/警告：${o.warnings.joinToString("；")}", R.color.status_warn_text, 11f, true))
        }
        return card
    }
}