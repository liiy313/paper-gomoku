package com.papergomoku.v3.pages

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.CoachReport
import com.papergomoku.model.Coord
import com.papergomoku.model.EngineOpinion
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.MoveReview
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.ReviewReport
import com.papergomoku.model.ThreatKind
import com.papergomoku.service.ProStore
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.analysis.AnalysisSection
import com.papergomoku.v3.analysis.AnalysisUiState
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSecondaryButton
import com.papergomoku.v3.components.PaperSectionHeader
import com.papergomoku.v3.components.PaperStatusPill
import com.papergomoku.v3.components.PaperStatusTone
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ------------------------------------------------------------------------------------------------
// 局面分析
// ------------------------------------------------------------------------------------------------

@Composable
internal fun PositionAnalysisSection(
    controller: AnalysisController,
    ui: AnalysisUiState,
) {
    val colors = PaperTheme.colors
    val result = ui.result?.takeIf { ui.resultMatchesPosition }
    val editing = ui.editing

    if (!editing) {
        PaperPrimaryButton(
            text = when {
                ui.busy -> "停止并保留"
                result != null -> "重新分析"
                else -> "开始分析"
            },
            onClick = if (ui.busy) controller::stopAnalysis else controller::startAnalysis,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = if (ui.busy) null else PaperIconKind.PLAY,
        )
        Spacer(Modifier.height(8.dp))
    }

    AnalysisStatusCard(ui = ui, result = result)

    if (result == null) {
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.card,
            padding = PaddingValues(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaperStatusPill("等待分析", PaperStatusTone.NEUTRAL)
                Spacer(Modifier.weight(1f))
                PaperStatusPill("${ui.cols}×${ui.rows} · ${ui.stoneCount} 手", PaperStatusTone.NEUTRAL)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (editing) "在棋盘上摆好局面后，点上方「完成摆棋」再开始分析。"
                else "分析当前${GameState.colorName(ui.analyzingColor)}的候选落点、威胁与引擎意见。",
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "档位 ${ui.tier.label}：${tierSummary(ui.tier)}。分析由真实 Rapfi 与兼容验证引擎计算；未运行的引擎和模型会明确标注未参与。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "胜率仅在有可靠校准依据时显示百分比；当前版本未完成目标机型与全尺寸自对弈校准，因此只显示「未校准估算」区间，无真实评分时不提供胜率。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
        }
        return
    }

    if (result.partial || result.cancelled) {
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(12.dp),
        ) {
            Text(
                text = if (result.cancelled) "已取消分析：以下为停止前已完成的部分结果，可能不完整。"
                else "部分结果：引擎仍在继续深搜，最终结论可能更新。",
                style = PaperTheme.type.label,
                color = colors.warning,
            )
        }
    }

    Spacer(Modifier.height(8.dp))
    ResultHeroCard(result)

    Spacer(Modifier.height(16.dp))
    PaperSectionHeader(
        title = "候选落点",
        supporting = "来自真实引擎输出 · 暖杏为第 1 候选，墨青/灰为第 2、3 候选",
    )
    Spacer(Modifier.height(8.dp))
    val candidates = result.candidates.sortedBy { it.rank }
    if (candidates.isEmpty()) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(14.dp),
        ) {
            Text(
                text = "当前没有合法候选点。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            candidates.forEach { c ->
                CandidateCard(candidate = c, onClick = { controller.focusCandidate(c) })
            }
        }
    }

    Spacer(Modifier.height(16.dp))
    EngineSummaryCard(result)

    Spacer(Modifier.height(16.dp))
    ThreatCard(result)

    Spacer(Modifier.height(16.dp))
    LlmSection(result)

    val live = ProStore.liveReview
    if (live != null) {
        Spacer(Modifier.height(16.dp))
        LiveReviewCard()
    }
}

private fun tierSummary(tier: com.papergomoku.model.AnalysisTier): String {
    val engines = when {
        !tier.useSecondEngine && !tier.useThirdEngine -> "仅 Rapfi 主力"
        tier.useSecondEngine && tier.useThirdEngine -> "Rapfi + 兼容验证/补充引擎"
        else -> "Rapfi + 部分验证引擎"
    }
    val llm = when (tier.llmStage) {
        com.papergomoku.model.LlmStage.NONE -> "不调用语言模型"
        com.papergomoku.model.LlmStage.PRIMARY_ONLY -> "主力 Qwen 解释"
        com.papergomoku.model.LlmStage.ALL -> "三个本地模型依次独立参与"
    }
    return "$engines，$llm，${tier.targetHint}"
}

@Composable
internal fun AnalysisStatusCard(ui: AnalysisUiState, result: ProAnalysisResult?) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PaperStatusPill(
                text = when {
                    ui.busy -> "分析中"
                    result?.cancelled == true -> "已停止"
                    result != null -> "分析完成"
                    else -> "待分析"
                },
                tone = when {
                    ui.busy -> PaperStatusTone.ACCENT
                    result?.cancelled == true -> PaperStatusTone.WARNING
                    result != null -> PaperStatusTone.SUCCESS
                    else -> PaperStatusTone.NEUTRAL
                },
            )
            Spacer(Modifier.weight(1f))
            if (ui.tier.targetHint.isNotBlank() && ui.busy) {
                Text(
                    text = "预算 ${ui.tier.targetHint}",
                    style = PaperTheme.type.caption,
                    color = colors.textTertiary,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = ui.statusText.ifBlank { "准备就绪" },
            style = PaperTheme.type.label.copy(lineHeight = 19.sp),
            color = if (ui.busy) colors.accent else colors.textSecondary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (ui.busy && ui.total > 0) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(colors.hairline, PaperRadii.pill),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((ui.step.toFloat() / ui.total.toFloat()).coerceIn(0.04f, 1f))
                            .height(4.dp)
                            .background(colors.accent, PaperRadii.pill),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${ui.step}/${ui.total}",
                    style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                    color = colors.accent,
                    maxLines = 1,
                )
            }
        }
        if (!ui.engineReady) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Rapfi 离线引擎尚未就绪：请先在「模型」页准备并校验离线资源。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.warning,
            )
        }
    }
}

@Composable
private fun ResultHeroCard(result: ProAnalysisResult) {
    val colors = PaperTheme.colors
    val best = result.best
    val w = result.winRate
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PaperStatusPill("引擎计算", PaperStatusTone.ACCENT)
            Spacer(Modifier.width(6.dp))
            PaperStatusPill("${result.tier.label} · ${result.elapsedMsTotal}ms", PaperStatusTone.NEUTRAL)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "分析${GameState.colorName(result.analyzingColor)} · ${result.cols}×${result.rows}",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(4.dp))
        if (best != null) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = best.coord,
                    style = PaperTheme.type.display.copy(fontSize = 32.sp, lineHeight = 38.sp),
                    color = colors.recommend,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f).padding(bottom = 4.dp)) {
                    Text(
                        text = "#${best.rank} 首选推荐",
                        style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = best.sources.joinToString("、").ifBlank { "真实引擎输出" },
                        style = PaperTheme.type.caption,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            val metrics = buildString {
                best.evalText?.let { append("评分 $it · ") }
                best.depth?.let { append("深度 $it · ") }
                best.nodes?.takeIf { it in 1..999_999_999L }?.let { append("节点 $it · ") }
                append(if (best.fromEngine) "来自真实引擎输出" else "确定性棋型补位（非引擎）")
            }
            Text(
                text = metrics,
                style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = best.explanation,
                style = PaperTheme.type.body,
                color = colors.textPrimary,
            )
        } else {
            Text(
                text = "没有可用候选点",
                style = PaperTheme.type.title,
                color = colors.textPrimary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairline),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = result.advantageText,
            style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        if (result.evalText != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "真实 Rapfi 评分：${result.evalText}",
                style = PaperTheme.type.caption,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        if (w == null) {
            PaperStatusPill("胜率：不提供", PaperStatusTone.NEUTRAL)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "未解析到真实 Rapfi 评分，或当前局面不满足估算条件；不猜测百分比。",
                style = PaperTheme.type.caption,
                color = colors.textSecondary,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaperStatusPill(
                    text = if (w.calibrated) "已校准 · ${w.confidence}" else "未校准估算 · 低可信度",
                    tone = if (w.calibrated) PaperStatusTone.SUCCESS else PaperStatusTone.WARNING,
                )
                Spacer(Modifier.width(6.dp))
                PaperStatusPill(
                    text = when (w.leader) {
                        GameState.BLACK -> "黑方倾向"
                        GameState.WHITE -> "白方倾向"
                        else -> "倾向不明"
                    },
                    PaperStatusTone.NEUTRAL,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "黑方 ${w.blackLow}%–${w.blackHigh}% · 白方 ${w.whiteLow}%–${w.whiteHigh}%",
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "依据：${w.basis}",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "棋盘图例：暖杏圆点为第 1 候选，墨青/灰为第 2、3 候选；红圈叉为必防点，橙虚线为对手活四危险点。候选与威胁分开呈现，语言模型不参与评分。",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun CandidateCard(candidate: CandidateInfo, onClick: () -> Unit) {
    val colors = PaperTheme.colors
    val first = candidate.rank == 1
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (first) colors.recommend.copy(alpha = 0.08f) else colors.surface, PaperRadii.cardSmall)
            .border(
                1.dp,
                if (first) colors.recommend.copy(alpha = 0.30f) else colors.hairline,
                PaperRadii.cardSmall,
            )
            .clip(PaperRadii.cardSmall)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .background(if (first) colors.recommend else colors.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${candidate.rank}",
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.Bold),
                    color = if (first) colors.onAccent else colors.onAccentSoft,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = candidate.coord,
                    style = PaperTheme.type.section.copy(fontWeight = FontWeight.SemiBold),
                    color = if (first) colors.recommend else colors.textPrimary,
                )
                Text(
                    text = candidate.sources.joinToString("、").ifBlank { if (candidate.fromEngine) "真实引擎" else "棋型补位" },
                    style = PaperTheme.type.caption,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "定位",
                style = PaperTheme.type.label,
                color = colors.accent,
            )
            PaperIcon(
                PaperIconKind.CHEVRON,
                Modifier.size(15.dp),
                tint = colors.accent,
            )
        }
        Spacer(Modifier.height(6.dp))
        val meta = buildString {
            candidate.evalText?.let { append("评分 $it · ") }
            candidate.depth?.let { append("深度 $it · ") }
            candidate.nodes?.takeIf { it in 1..999_999_999L }?.let { append("节点 $it · ") }
            append(if (candidate.fromEngine) "来自真实引擎输出" else "非引擎：确定性棋型补位")
        }
        Text(
            text = meta,
            style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = candidate.explanation,
            style = PaperTheme.type.body,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun EngineSummaryCard(result: ProAnalysisResult) {
    val colors = PaperTheme.colors
    var expanded by remember(result.id) { mutableStateOf(false) }
    val participating = result.engineOpinions.filter { it.available && it.x != null && it.y != null }
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(16.dp),
    ) {
        PaperSectionHeader(
            title = "多引擎意见",
            supporting = "只标注真实参与并返回结果的引擎；未运行/不兼容会写明原因",
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            result.engineOpinions.forEach { op ->
                val active = op.available && op.x != null && op.y != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(if (active) colors.success else colors.textTertiary.copy(alpha = 0.55f), CircleShape),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${op.engineName} ${op.engineVersion} · ${op.role}",
                            style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                            color = if (active) colors.textPrimary else colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (active) {
                                "已参与 · 首选 ${op.coord}" + (op.evalText?.let { " · 评分 $it" } ?: "")
                            } else {
                                (if (!op.compatible) "不兼容/跳过" else "未参与/不可用") + "：" + op.note.ifBlank { "未提供有效结果" }
                            },
                            style = PaperTheme.type.caption,
                            color = if (active) colors.textSecondary else colors.textTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (active) {
                        PaperStatusPill("已参与", PaperStatusTone.SUCCESS)
                    } else {
                        PaperStatusPill("未参与", PaperStatusTone.NEUTRAL)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (result.divergence) colors.warning.copy(alpha = 0.10f) else colors.accentSoft.copy(alpha = 0.65f),
                    RoundedCornerShape(14.dp),
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column {
                Text(
                    text = if (result.divergence) "引擎存在分歧" else "引擎意见",
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = if (result.divergence) colors.warning else colors.onAccentSoft,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = result.divergenceNote.ifBlank {
                        if (participating.size >= 2) "当前参与引擎的首选点一致。" else "当前只有一个引擎返回了有效首选点，无法比较分歧。"
                    },
                    style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                    color = if (result.divergence) colors.warning else colors.onAccentSoft,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PaperRadii.pill)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = { expanded = !expanded },
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = if (expanded) "收起引擎技术细节" else "展开引擎技术细节",
                style = PaperTheme.type.label,
                color = colors.accent,
            )
            Spacer(Modifier.width(4.dp))
            PaperIcon(
                if (expanded) PaperIconKind.CHEVRON else PaperIconKind.CHEVRON_DOWN,
                Modifier.size(15.dp),
                tint = colors.accent,
            )
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                result.engineOpinions.forEach { op -> EngineDetailCard(op) }
                val notes = buildList {
                    if (result.verificationNotes.isNotEmpty()) {
                        add("复核记录：${result.verificationNotes.joinToString("；")}")
                    }
                    if (result.stageNotes.isNotEmpty()) {
                        add("阶段记录：${result.stageNotes.joinToString("；")}")
                    }
                    if (result.resourceNote.isNotBlank()) {
                        add("资源状态：${result.resourceNote}")
                    }
                }
                if (notes.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceMuted, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            notes.forEach { note ->
                                Text(
                                    text = note,
                                    style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineDetailCard(op: EngineOpinion) {
    val colors = PaperTheme.colors
    val active = op.available && op.x != null && op.y != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceMuted, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = "${op.engineName} ${op.engineVersion} · ${op.role}",
            style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (active) colors.textPrimary else colors.textSecondary,
        )
        Spacer(Modifier.height(3.dp))
        val body = when {
            !op.compatible -> "不兼容/跳过：${op.note.ifBlank { "不适用于当前棋盘或局面" }}"
            !op.available -> "不可用/失败：${op.note.ifBlank { "未提供有效结果" }}"
            op.coord == null -> "无有效落点：${op.note}"
            else -> buildString {
                append("首选 ${op.coord}")
                op.evalText?.let { append(" · 评分 $it") }
                op.depth?.let { append(" · 深度 $it") }
                op.nodes?.takeIf { it in 1..999_999_999L }?.let { append(" · 节点 $it") }
                op.speed?.let { append(" · 速度 $it 节点/秒") }
                op.elapsedMs?.let { append(" · 耗时 ${it}ms") }
                if (op.note.isNotBlank()) append("\n${op.note}")
            }
        }
        Text(
            text = body,
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp, fontFeatureSettings = "tnum"),
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun ThreatCard(result: ProAnalysisResult) {
    val colors = PaperTheme.colors
    val mine = result.threats.side(result.analyzingColor)
    val opp = result.threats.side(GameState.opponent(result.analyzingColor))
    val oppName = GameState.colorName(opp.color)
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(16.dp),
    ) {
        PaperSectionHeader(
            title = "攻防与威胁",
            supporting = "确定性棋型扫描，不等同于专业引擎评分；与候选落点分开呈现",
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "进攻机会：立即成五点 ${formatPoints(mine.immediateWinPoints)}；可形成活四 ${formatPoints(mine.openFourCreationPoints)}；可形成活三 ${formatPoints(mine.openThreeCreationPoints)}。",
            style = PaperTheme.type.body,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "防守压力：$oppName 下一手成五点 ${formatPoints(opp.immediateWinPoints)}；$oppName 可形成活四 ${formatPoints(opp.openFourCreationPoints)}。",
            style = PaperTheme.type.body,
            color = if (opp.immediateWinPoints.isEmpty()) colors.textPrimary else colors.danger,
        )
        if (result.threats.mustBlock.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "必须封堵",
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.danger,
                )
                result.threats.mustBlock.take(4).forEach { pair ->
                    PaperStatusPill(Coord.name(pair.first, pair.second), PaperStatusTone.DANGER)
                }
            }
        }
        if (result.threats.opponentOpenFourDanger.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "活四危险",
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.warning,
                )
                result.threats.opponentOpenFourDanger.take(4).forEach { pair ->
                    PaperStatusPill(Coord.name(pair.first, pair.second), PaperStatusTone.WARNING)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "黑方棋型：${result.threats.black.threats.take(5).joinToString("；") { it.description }.ifEmpty { "暂未扫描到明显棋型" }}",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "白方棋型：${result.threats.white.threats.take(5).joinToString("；") { it.description }.ifEmpty { "暂未扫描到明显棋型" }}",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textSecondary,
        )
    }
}

private fun formatPoints(points: List<Pair<Int, Int>>, limit: Int = 4): String =
    points.take(limit).joinToString("、") { Coord.name(it.first, it.second) }.ifEmpty { "无" }

@Composable
private fun LlmSection(result: ProAnalysisResult) {
    val colors = PaperTheme.colors
    PaperSectionHeader(
        title = "本地模型解释",
        supporting = "与引擎计算分开呈现 · 三个本地模型各自独立推理 · 输出经过坐标/百分比约束",
    )
    Spacer(Modifier.height(8.dp))
    if (result.llmOpinions.isEmpty()) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(14.dp),
        ) {
            Text(
                text = "当前档位未生成语言模型意见。模型解释不参与候选评分，也不会被伪装成已参与。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        result.llmOpinions.forEach { opinion -> LlmCard(opinion, result) }
    }
}

@Composable
private fun LlmCard(o: LlmOpinion, result: ProAnalysisResult) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = o.role,
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = if (o.available) colors.accent else colors.textSecondary,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = o.modelName,
                    style = PaperTheme.type.caption,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PaperStatusPill(
                text = if (o.available) "实际推理" else "未参与",
                tone = if (o.available) PaperStatusTone.ACCENT else PaperStatusTone.NEUTRAL,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (!o.available) {
            Text(
                text = o.error ?: o.text.ifBlank { "模型未下载、未启用或资源不足，本次未参与。" },
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
        } else {
            val meta = buildString {
                o.elapsedMs?.let { append("耗时 ${it}ms") }
                o.tokensPerSec?.let {
                    if (isNotEmpty()) append(" · ")
                    append(String.format(Locale.US, "%.1f", it))
                    append(" tokens/s")
                }
                if (isNotEmpty()) append(" · ")
                append("本机 CPU llama.cpp 实际推理")
            }
            Text(
                text = meta,
                style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "模型解释可能存在推测或表述不准，仅供理解；棋力结论以引擎结果和候选评分为准。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
            val modelNotes = modelBoundaryNotes(result, o.text)
            if (modelNotes.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.warning.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "模型推断核验 · 请以引擎结果为准",
                            style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.warning,
                        )
                        modelNotes.forEach { note ->
                            Text(
                                text = "· $note",
                                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                                color = colors.warning,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            SectionedText(text = o.text.ifBlank { "（模型输出为空）" })
            if (o.warnings.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.warning.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "数据约束器清洗：${o.warnings.joinToString("；")}",
                        style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                        color = colors.warning,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveReviewCard() {
    val colors = PaperTheme.colors
    val live = ProStore.liveReview ?: return
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(14.dp),
    ) {
        PaperSectionHeader(
            title = "对手实时评价",
            supporting = "基于当前棋盘逐步重建；未生成时不会补造",
        )
        Spacer(Modifier.height(8.dp))
        val title = ProStore.liveReviewLabel.ifBlank {
            "第 ${live.index + 1} 手 ${GameState.colorName(live.moverColor)} ${live.coord}"
        }
        Text(
            text = "$title · 评价：${live.grade}",
            style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = live.summary,
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "引擎参考：${live.engineBestCoord ?: "未参与"}；${live.note}",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textTertiary,
        )
    }
}

// ------------------------------------------------------------------------------------------------
// 棋局复盘
// ------------------------------------------------------------------------------------------------

@Composable
internal fun ReviewAnalysisSection(controller: AnalysisController, ui: AnalysisUiState) {
    val colors = PaperTheme.colors
    val report = ui.review?.takeIf { ui.reviewMatchesPosition }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaperPrimaryButton(
            text = when {
                ui.reviewBusy -> "停止复盘"
                report != null -> "重新逐步复盘"
                else -> "开始逐步复盘"
            },
            onClick = if (ui.reviewBusy) controller::stopReview else controller::startReview,
            modifier = Modifier.weight(1.25f),
            leadingIcon = if (ui.reviewBusy) null else PaperIconKind.REVIEW,
        )
        if (ui.selectedReviewIndex != null) {
            PaperSecondaryButton(
                text = "回到终局",
                onClick = controller::returnToCurrentPosition,
                modifier = Modifier.weight(0.85f),
            )
        }
    }
    Spacer(Modifier.height(8.dp))

    if (ui.reviewBusy || ui.reviewStatusText.isNotBlank()) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaperStatusPill(
                    text = if (ui.reviewBusy) "复盘中" else "复盘状态",
                    tone = if (ui.reviewBusy) PaperStatusTone.ACCENT else PaperStatusTone.NEUTRAL,
                )
                Spacer(Modifier.weight(1f))
                if (ui.reviewBusy && ui.reviewTotal > 0) {
                    Text(
                        text = "${ui.reviewStep}/${ui.reviewTotal}",
                        style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                        color = colors.accent,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = ui.reviewStatusText,
                style = PaperTheme.type.label.copy(lineHeight = 19.sp),
                color = if (ui.reviewBusy) colors.accent else colors.textSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (ui.reviewBusy && ui.reviewTotal > 0) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(colors.hairline, PaperRadii.pill),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((ui.reviewStep.toFloat() / ui.reviewTotal.toFloat()).coerceIn(0.03f, 1f))
                            .height(4.dp)
                            .background(colors.accent, PaperRadii.pill),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (report == null) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.card,
            padding = PaddingValues(18.dp),
        ) {
            Text(
                text = "逐手重建历史局面",
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "复盘会按录入顺序，在每一手落子前重新构造历史局面，用确定性棋型 + Rapfi 短搜索评价；不会用最终棋盘位置倒推。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "模型只可基于真实复盘数据补充叙述；失败或资源不足时明确标明规则化报告，不伪造模型参与。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
        }
        return
    }

    ReviewOverviewCard(report = report, ui = ui)
    Spacer(Modifier.height(8.dp))

    val selectedMove = report.moves.firstOrNull { it.index == ui.selectedReviewIndex }
    if (selectedMove != null) {
        ReviewSelectedMoveCard(move = selectedMove, controller = controller)
        Spacer(Modifier.height(8.dp))
    }

    val narrative = report.llmNarrative
    if (!narrative.isNullOrBlank()) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.card,
            padding = PaddingValues(16.dp),
        ) {
            PaperSectionHeader(
                title = "教练式整盘总结",
                supporting = "语言模型只引用真实复盘数据；数字与坐标受约束",
            )
            Spacer(Modifier.height(8.dp))
            SectionedText(text = narrative)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "生成方式：${report.generatedBy}",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (report.turningPoints.isNotEmpty()) {
        PaperSectionHeader(
            title = "关键转折、失误与机会",
            supporting = "点击任意一手可回到对应历史局面",
        )
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            report.turningPoints.forEach { move ->
                ReviewMoveRow(
                    move = move,
                    selected = ui.selectedReviewIndex == move.index,
                    highlight = true,
                    onClick = { controller.selectReviewMove(move.index) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    if (report.bestMoves.isNotEmpty()) {
        PaperSectionHeader(title = "高光棋步", supporting = "与历史局面下 Rapfi 首选一致或形成有效战术")
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            report.bestMoves.forEach { move ->
                ReviewMoveRow(
                    move = move,
                    selected = ui.selectedReviewIndex == move.index,
                    highlight = false,
                    onClick = { controller.selectReviewMove(move.index) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    var visibleCount by remember(report) { mutableStateOf(20) }
    PaperSectionHeader(
        title = "逐手评价（共 ${report.moves.size} 手）",
        supporting = "点击任一手查看该手落子后的局面与评价",
    )
    Spacer(Modifier.height(6.dp))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        report.moves.take(visibleCount).forEach { move ->
            ReviewMoveRow(
                move = move,
                selected = ui.selectedReviewIndex == move.index,
                highlight = false,
                onClick = { controller.selectReviewMove(move.index) },
            )
        }
    }
    if (visibleCount < report.moves.size) {
        Spacer(Modifier.height(8.dp))
        PaperSecondaryButton(
            text = "显示更多（剩余 ${report.moves.size - visibleCount} 手）",
            onClick = { visibleCount = (visibleCount + 20).coerceAtMost(report.moves.size) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ReviewOverviewCard(report: ReviewReport, ui: AnalysisUiState) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PaperStatusPill(
                text = if (report.engineUsed) "引擎参与逐手评价" else "仅棋型初筛 · 低可信度",
                tone = if (report.engineUsed) PaperStatusTone.ACCENT else PaperStatusTone.WARNING,
            )
            Spacer(Modifier.weight(1f))
            PaperStatusPill("${report.cols}×${report.rows} · ${report.totalMoves} 手", PaperStatusTone.NEUTRAL)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = report.overall,
            style = PaperTheme.type.body,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccuracyTile(
                label = "黑方高质量棋步占比",
                value = report.accuracyBlack?.let { "${it.toInt()}%" } ?: "暂无",
                summary = report.blackSummary,
                modifier = Modifier.weight(1f),
            )
            AccuracyTile(
                label = "白方高质量棋步占比",
                value = report.accuracyWhite?.let { "${it.toInt()}%" } ?: "暂无",
                summary = report.whiteSummary,
                modifier = Modifier.weight(1f),
            )
        }
        if (report.suggestions.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "改进建议",
                style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accent,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = report.suggestions,
                style = PaperTheme.type.body,
                color = colors.textPrimary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "数据口径：高质量棋步占比 = 与 Rapfi 首选一致或达到战术好棋的比例；不是精确胜率，也不等同于真人段位。",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textTertiary,
        )
        if (ui.selectedReviewIndex == null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "点击下方任意一手，可把棋盘切到该手之后的局面并继续分析。",
                style = PaperTheme.type.caption,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun AccuracyTile(
    label: String,
    value: String,
    summary: String,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    Column(
        modifier = modifier
            .background(colors.surfaceMuted, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            style = PaperTheme.type.caption,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = PaperTheme.type.title.copy(fontFeatureSettings = "tnum"),
            color = colors.accent,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = summary,
            style = PaperTheme.type.caption.copy(lineHeight = 16.sp),
            color = colors.textSecondary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReviewSelectedMoveCard(move: MoveReview, controller: AnalysisController) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PaperStatusPill(
                text = "正在查看第 ${move.index + 1} 手后的局面",
                PaperStatusTone.ACCENT,
            )
            Spacer(Modifier.weight(1f))
            GradePill(move.grade)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "第 ${move.index + 1} 手 · ${GameState.colorName(move.moverColor)} ${move.coord}",
            style = PaperTheme.type.section,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = move.summary,
            style = PaperTheme.type.body,
            color = colors.textPrimary,
        )
        if (move.engineBestCoord != null || move.evalText != null) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = "Rapfi 在重建局面下的首选：${move.engineBestCoord ?: "—"}" +
                    (move.evalText?.let { " · 评分 $it" } ?: ""),
                style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
            )
        }
        if (move.note.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = move.note,
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaperPrimaryButton(
                text = "继续分析",
                onClick = { controller.continueFromReview(move.index) },
                modifier = Modifier.weight(1.2f),
                leadingIcon = PaperIconKind.ANALYSIS,
            )
            PaperSecondaryButton(
                text = "回到终局",
                onClick = controller::returnToCurrentPosition,
                modifier = Modifier.weight(0.8f),
            )
        }
    }
}

@Composable
private fun ReviewMoveRow(
    move: MoveReview,
    selected: Boolean,
    highlight: Boolean,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val bg = when {
        selected -> colors.accentSoft
        highlight -> colors.warning.copy(alpha = 0.08f)
        else -> colors.surface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, RoundedCornerShape(16.dp))
            .border(
                1.dp,
                if (selected) colors.accent.copy(alpha = 0.35f) else colors.hairline,
                RoundedCornerShape(16.dp),
            )
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .background(
                    if (move.moverColor == GameState.BLACK) colors.blackStone else colors.whiteStone,
                    CircleShape,
                )
                .border(1.dp, colors.stoneStroke, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "第 ${move.index + 1} 手 · ${GameState.colorName(move.moverColor)} ${move.coord}",
                style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = move.summary,
                style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        GradePill(move.grade)
    }
}

@Composable
private fun GradePill(grade: String) {
    val tone = when {
        grade.startsWith("错失") || grade.startsWith("严重失误") -> PaperStatusTone.DANGER
        grade.startsWith("失误") || grade.startsWith("可疑") -> PaperStatusTone.WARNING
        grade.startsWith("最佳") || grade.startsWith("极佳") || grade.startsWith("制胜") -> PaperStatusTone.SUCCESS
        grade.startsWith("优秀") || grade.startsWith("好棋") -> PaperStatusTone.ACCENT
        else -> PaperStatusTone.NEUTRAL
    }
    PaperStatusPill(grade.substringBefore("（"), tone)
}

// ------------------------------------------------------------------------------------------------
// AI 教练
// ------------------------------------------------------------------------------------------------

@Composable
internal fun CoachAnalysisSection(controller: AnalysisController, ui: AnalysisUiState) {
    val colors = PaperTheme.colors
    val result = ui.result?.takeIf { ui.resultMatchesPosition }
    if (result == null) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.card,
            padding = PaddingValues(18.dp),
        ) {
            Text(
                text = "还没有可讲解的分析结果",
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "AI 教练只基于真实引擎分析结果做中文解释；请先在「局面分析」完成一次分析。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(12.dp))
            PaperPrimaryButton(
                text = "去完成局面分析",
                onClick = { controller.selectSection(AnalysisSection.POSITION) },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = PaperIconKind.ANALYSIS,
            )
        }
        return
    }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(16.dp),
    ) {
        PaperSectionHeader(
            title = "讲解依据",
            supporting = "全部来自上方真实分析数据；教练不会新增评分、胜率或未验证坐标",
        )
        Spacer(Modifier.height(8.dp))
        val best = result.best
        Text(
            text = if (best != null) {
                "首选 ${best.coord}（${best.sources.joinToString("、")}）" +
                    (best.evalText?.let { " · 评分 $it" } ?: "") +
                    "；分析${GameState.colorName(result.analyzingColor)} · ${result.tier.label}"
            } else {
                "当前没有可用候选点；分析${GameState.colorName(result.analyzingColor)} · ${result.tier.label}"
            },
            style = PaperTheme.type.body.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "参与引擎：" + result.engineOpinions.joinToString("；") { op ->
                if (op.available && op.coord != null) "${op.engineName}→${op.coord}" else "${op.engineName} 未参与"
            },
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "威胁：" + result.threats.mustBlock.joinToString("、") { Coord.name(it.first, it.second) }
                .let { if (it.isBlank()) "未见必须封堵的立即成五点" else "必须封堵 $it" },
            style = PaperTheme.type.caption,
            color = colors.textSecondary,
        )
        result.winRate?.let { w ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = "胜率区间（${if (w.calibrated) "已校准" else "未校准估算·低可信度"}）：${w.shortText()}",
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
    }
    Spacer(Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaperPrimaryButton(
            text = when {
                ui.coachBusy -> "停止生成"
                ui.coachMatchesResult -> "重新生成讲解"
                else -> "生成教练讲解"
            },
            onClick = if (ui.coachBusy) controller::stopCoach else controller::generateCoach,
            modifier = Modifier.weight(1.25f),
            leadingIcon = if (ui.coachBusy) null else PaperIconKind.COACH,
        )
        PaperSecondaryButton(
            text = "重新分析",
            onClick = { controller.selectSection(AnalysisSection.POSITION) },
            modifier = Modifier.weight(0.85f),
        )
    }
    Spacer(Modifier.height(8.dp))

    if (ui.coachBusy || ui.coachStatusText.isNotBlank()) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaperStatusPill(
                    text = if (ui.coachBusy) "讲解中" else "教练状态",
                    tone = if (ui.coachBusy) PaperStatusTone.ACCENT else PaperStatusTone.NEUTRAL,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = ui.coachStatusText,
                style = PaperTheme.type.label.copy(lineHeight = 19.sp),
                color = if (ui.coachBusy) colors.accent else colors.textSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    val coach = ui.coach?.takeIf { ui.coachMatchesResult }
    if (coach == null) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.card,
            padding = PaddingValues(18.dp),
        ) {
            Text(
                text = "用通俗中文解释这一步为什么好、对手可能怎样回应，以及当前最大威胁。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Qwen2.5-1.5B 已下载、档位/资源允许时会在本机 CPU 实际推理；否则自动退回基于真实数据的规则化讲解，并明确标明未调用模型。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
        }
    } else {
        CoachReportCard(coach, result)
    }
}

/**
 * 对语言模型教练输出做轻量事实边界核验：发现与真实棋型扫描冲突的威胁判断、
 * 或没有校准依据的“胜率/必胜”措辞时，明确标注为未验证推测，避免当成确定结论。
 */
internal fun modelBoundaryNotes(result: ProAnalysisResult, text: String): List<String> {
    val notes = LinkedHashSet<String>()
    if (Regex("胜率|胜算|必胜").containsMatchIn(text)) {
        val w = result.winRate
        if (w == null || !w.calibrated) {
            notes.add("模型使用了“胜率/必胜”等措辞，但当前没有校准胜率；不能把模型措辞当成胜率结论。")
        }
    }
    val claimRegex = Regex("(黑棋|黑方|白棋|白方)[^。；\\n]{0,10}(成五点|五连|活四|冲四|双四|四三|双三|活三|眠三)")
    claimRegex.findAll(text).forEach { m ->
        val color = if (m.groupValues[1].startsWith("黑")) GameState.BLACK else GameState.WHITE
        val claimKind = m.groupValues[2]
        val side = result.threats.side(color)
        val formed = m.value.contains("形成")
        val hasThreat = when (claimKind) {
            "成五点", "五连" -> side.immediateWinPoints.isNotEmpty() || side.threats.any { it.kind == ThreatKind.FIVE }
            "活四" -> side.threats.any { it.kind == ThreatKind.OPEN_FOUR } ||
                (formed && side.openFourCreationPoints.isNotEmpty())
            "活三" -> side.threats.any { it.kind == ThreatKind.OPEN_THREE } ||
                (formed && side.openThreeCreationPoints.isNotEmpty())
            else -> side.threats.any { it.kind.label == claimKind }
        }
        if (!hasThreat) {
            notes.add("模型提到“${m.value.trim()}”，但确定性棋型扫描未报告该项，属于未经引擎验证的推测。")
        }
    }
    return notes.toList()
}

@Composable
private fun CoachReportCard(report: CoachReport, result: ProAnalysisResult) {
    val colors = PaperTheme.colors
    val locale = LocalConfiguration.current.locales[0]
    val deterministic = report.generatedBy.contains("确定性教练模板")
    val boundaryNotes = remember(report.text, result.id, deterministic) {
        if (deterministic) emptyList() else modelBoundaryNotes(result, report.text)
    }
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PaperStatusPill(
                text = if (deterministic) "确定性规则化讲解" else "本地模型讲解",
                tone = if (deterministic) PaperStatusTone.WARNING else PaperStatusTone.ACCENT,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = SimpleDateFormat("MM-dd HH:mm", locale).format(Date(report.createdAt)),
                style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                color = colors.textTertiary,
            )
        }
        if (!deterministic) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "语言模型解释仅供理解，可能存在推测或表述不准；棋力结论以「讲解依据」中的引擎/棋型数据为准。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(10.dp))
        if (boundaryNotes.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.warning.copy(alpha = 0.11f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "模型推断核验 · 请以下方“讲解依据”和引擎结果为准",
                        style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
                        color = colors.warning,
                    )
                    boundaryNotes.forEach { note ->
                        Text(
                            text = "· $note",
                            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                            color = colors.textSecondary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        SectionedText(text = report.text)
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairline),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "生成方式：${report.generatedBy}",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "说明：语言模型只参考结构化真实数据，输出中的越界坐标/百分比/指标会被数据约束器替换；教练解释不替代引擎计算。",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textTertiary,
        )
    }
}

// ------------------------------------------------------------------------------------------------
// 通用可读分段
// ------------------------------------------------------------------------------------------------

private data class TextBlock(val heading: String?, val body: String)

private fun parseBlocks(raw: String): List<TextBlock> {
    val blocks = ArrayList<TextBlock>()
    var heading: String? = null
    val body = StringBuilder()
    fun flush() {
        val text = body.toString().trim()
        if (text.isNotEmpty() || heading != null) blocks.add(TextBlock(heading, text))
        heading = null
        body.clear()
    }
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
    for (line in lines) {
        val t = line.trim()
        when {
            t.startsWith("【") && t.endsWith("】") && t.length > 2 -> {
                flush()
                heading = t
            }
            t.isEmpty() -> {
                if (heading == null) flush() else body.append("\n")
            }
            else -> {
                if (body.isNotEmpty()) body.append("\n")
                body.append(t)
            }
        }
    }
    flush()
    return blocks
}

@Composable
private fun SectionedText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val blocks = remember(text) { parseBlocks(text) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            if (block.heading != null) {
                Text(
                    text = block.heading,
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accent,
                )
            }
            if (block.body.isNotEmpty()) {
                Text(
                    text = block.body,
                    style = PaperTheme.type.body.copy(lineHeight = 23.sp),
                    color = colors.textPrimary,
                )
            }
        }
    }
}