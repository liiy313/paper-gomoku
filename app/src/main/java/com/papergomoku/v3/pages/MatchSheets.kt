package com.papergomoku.v3.pages

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSecondaryButton
import com.papergomoku.v3.components.PaperStatusPill
import com.papergomoku.v3.components.PaperStatusTone
import com.papergomoku.v3.liquid.TierBudgetDetailContent
import com.papergomoku.v3.liquid.codexIndex
import com.papergomoku.v3.liquid.codexIndexToTier
import com.papergomoku.v3.liquid.codexLevelName
import com.papergomoku.v3.liquid.codexTierBudgetText
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperTheme

// ---------------------------------------------------------------- 执棋方

@Composable
fun MatchSideSheetContent(
    controller: MatchController,
    onDone: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        if (ui.stoneCount > 0) {
            MatchBanner(
                text = "选择后将清空当前 ${ui.stoneCount} 手棋局并重新开局；AI 执黑可自动开局，或由你指定黑棋首手。",
                tone = BannerTone.WARNING,
            )
        } else {
            Text(
                text = "首次开局先选择 AI 执棋方；AI 执黑可自动开局或由你选首手。之后你只录入对手落子，系统自动处理棋子颜色与 AI 回合。",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(12.dp))
        MatchOptionRow(
            title = "AI 执黑 · 自动开局",
            description = "AI 自动给出黑棋首手；之后你只录入对手白棋。",
            selected = !ui.proMode && ui.myColor == GameState.BLACK && !ui.manualBlackOpening,
            onClick = {
                controller.selectSide(GameState.BLACK, manualOpening = false)
                onDone()
            },
        )
        Spacer(Modifier.height(8.dp))
        MatchOptionRow(
            title = "AI 执黑 · 我选首手",
            description = "你先点选黑棋首手位置；再录入对方白棋，AI 自动下黑棋。",
            selected = !ui.proMode && ui.myColor == GameState.BLACK && ui.manualBlackOpening,
            onClick = {
                controller.selectSide(GameState.BLACK, manualOpening = true)
                onDone()
            },
        )
        Spacer(Modifier.height(8.dp))
        MatchOptionRow(
            title = "AI 执白 · 后手",
            description = "你先录入对手黑棋第一手；AI 自动落下白棋并接管自己的回合，无需切换黑白。",
            selected = !ui.proMode && ui.myColor == GameState.WHITE,
            onClick = {
                controller.selectSide(GameState.WHITE)
                onDone()
            },
        )
        if (!ui.engineReady) {
            Spacer(Modifier.height(10.dp))
            MatchBanner(
                text = "Rapfi 离线引擎尚未准备：自动开局和 AI 应手需要先准备引擎资源；「我选首手」仍可先落黑，录入白棋后再准备引擎。",
                tone = BannerTone.WARNING,
            )
        }
        Spacer(Modifier.height(14.dp))
        MatchDivider()
        Spacer(Modifier.height(12.dp))
        PaperSecondaryButton(
            text = "进入专业分析模式",
            onClick = {
                controller.switchToProMode()
                onDone()
            },
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = PaperIconKind.ANALYSIS,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "专业模式可自由录入黑白，并调用 Rapfi + PentaZen / blupig 三引擎、验证器与本地语言模型。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------- 棋盘尺寸

@Composable
fun MatchSizeSheetContent(
    controller: MatchController,
    onDone: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    var colsText by remember { mutableStateOf(ui.cols.toString()) }
    var rowsText by remember { mutableStateOf(ui.rows.toString()) }
    val cols = colsText.toIntOrNull()
    val rows = rowsText.toIntOrNull()
    val valid = cols != null && rows != null && GameState.validSize(cols) && GameState.validSize(rows)
    fun setPreset(c: Int, r: Int) {
        colsText = c.toString()
        rowsText = r.toString()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaperStatusPill("5–40 任意矩形", PaperStatusTone.ACCENT)
            PaperStatusPill("列 / 行独立", PaperStatusTone.NEUTRAL)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SizeStepper(
                label = "列数",
                value = colsText,
                rangeHint = "A–AN",
                modifier = Modifier.weight(1f),
                onChange = { text ->
                    if (text.length <= 2 && text.all { it.isDigit() }) colsText = text
                },
                onStep = { delta ->
                    val cur = colsText.toIntOrNull() ?: ui.cols
                    colsText = (cur + delta).coerceIn(GameState.MIN_SIZE, GameState.MAX_SIZE).toString()
                },
            )
            SizeStepper(
                label = "行数",
                value = rowsText,
                rangeHint = "1–40",
                modifier = Modifier.weight(1f),
                onChange = { text ->
                    if (text.length <= 2 && text.all { it.isDigit() }) rowsText = text
                },
                onStep = { delta ->
                    val cur = rowsText.toIntOrNull() ?: ui.rows
                    rowsText = (cur + delta).coerceIn(GameState.MIN_SIZE, GameState.MAX_SIZE).toString()
                },
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "常用尺寸",
            style = PaperTheme.type.label,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PresetChip("10×10", cols == 10 && rows == 10, Modifier.weight(1f)) { setPreset(10, 10) }
            PresetChip("12×12", cols == 12 && rows == 12, Modifier.weight(1f)) { setPreset(12, 12) }
            PresetChip("15×15", cols == 15 && rows == 15, Modifier.weight(1f)) { setPreset(15, 15) }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PresetChip("19×19", cols == 19 && rows == 19, Modifier.weight(1f)) { setPreset(19, 19) }
            PresetChip("20×20", cols == 20 && rows == 20, Modifier.weight(1f)) { setPreset(20, 20) }
            PresetChip("12×18 矩形", cols == 12 && rows == 18, Modifier.weight(1f)) { setPreset(12, 18) }
        }
        Spacer(Modifier.height(12.dp))
        if (valid) {
            Text(
                text = "当前设置：$cols 列 × $rows 行",
                style = PaperTheme.type.body.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
        } else {
            Text(
                text = "请输入 5–40 的整数（列与行可不同）",
                style = PaperTheme.type.body,
                color = colors.danger,
            )
        }
        if (ui.stoneCount > 0) {
            Spacer(Modifier.height(8.dp))
            MatchBanner(
                text = "修改尺寸会清空当前 ${ui.stoneCount} 颗棋子，避免旧棋子坐标错乱；已选的执棋方 / 模式设置保留。",
                tone = BannerTone.WARNING,
            )
        }
        Spacer(Modifier.height(12.dp))
        PaperPrimaryButton(
            text = if (ui.stoneCount > 0) "清空并应用" else "应用尺寸",
            onClick = {
                if (valid) {
                    val ok = controller.applyBoardSize(cols!!, rows!!)
                    if (ok) onDone()
                }
            },
            enabled = valid,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SizeStepper(
    label: String,
    value: String,
    rangeHint: String,
    onChange: (String) -> Unit,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val shape = RoundedCornerShape(14.dp)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, style = PaperTheme.type.label, color = colors.textSecondary)
            Spacer(Modifier.weight(1f))
            Text(text = rangeHint, style = PaperTheme.type.caption, color = colors.textTertiary)
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepButton("−", "减少$label", Modifier.size(42.dp)) { onStep(-1) }
            Spacer(Modifier.width(4.dp))
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = PaperTheme.type.bodyLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .semantics { contentDescription = "${label}输入" },
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .background(colors.surface, shape)
                            .border(1.dp, colors.hairline, shape)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = "5–40",
                                style = PaperTheme.type.body,
                                color = colors.textTertiary,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(4.dp))
            StepButton("+", "增加$label", Modifier.size(42.dp)) { onStep(1) }
        }
    }
}

@Composable
private fun StepButton(
    label: String,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceMuted)
            .border(1.dp, colors.hairline, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = PaperTheme.type.bodyLarge.copy(
                fontWeight = FontWeight.Medium,
                fontSize = 19.sp,
                lineHeight = 20.sp,
            ),
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PresetChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    val shape = PaperRadii.pill
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surface, shape)
            .border(1.dp, if (selected) colors.accent.copy(alpha = 0.45f) else colors.hairline, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = PaperTheme.type.label.copy(fontSize = 12.5.sp),
            color = if (selected) colors.onAccentSoft else colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------- AI 强度

@Composable
fun MatchStrengthSheetContent(
    controller: MatchController,
    onDone: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Strength.entries.forEachIndexed { index, strength ->
            if (index > 0) Spacer(Modifier.height(8.dp))
            val desc = when (strength) {
                Strength.EASY -> "快速给出基础落点，适合随手练习"
                Strength.NORMAL -> "速度与攻防兼顾的日常对弈"
                Strength.STRONG -> "更稳的攻防判断，推荐默认使用"
                Strength.STRONGEST -> "最强搜索，关键局面更可靠"
            }
            val budget = "${strength.timeMs / 1000.0}s 时间预算" + if (strength.maxDepth >= 99) " · 深度自适应" else " · 最多 ${strength.maxDepth} 层"
            MatchOptionRow(
                title = strength.label,
                description = "$desc · $budget",
                selected = ui.strength == strength,
                onClick = {
                    controller.setStrength(strength)
                    onDone()
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "强度只改变 AI 每次计算的时间预算与搜索深度；不改变棋盘规则，也不影响专业分析的档位设置。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
    }
}

// ---------------------------------------------------------------- 模式 / 档位 / 清空确认

@Composable
fun MatchModeSheetContent(
    controller: MatchController,
    onDone: () -> Unit,
    onRequestSwitchToAuto: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        MatchOptionRow(
            title = "全自动代脑",
            description = "只录入对手落子；系统自动处理棋子颜色与 AI 回合，并提供真实推荐落点。",
            selected = !ui.proMode,
            onClick = {
                if (ui.proMode) onRequestSwitchToAuto() else onDone()
            },
        )
        Spacer(Modifier.height(8.dp))
        MatchOptionRow(
            title = "专业分析",
            description = "自由录入黑白、选择分析方与档位；三引擎 + 验证器 + 可选本地语言模型协同分析。",
            selected = ui.proMode,
            onClick = {
                if (!ui.proMode) controller.switchToProMode()
                onDone()
            },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "切换模式不会修改棋盘规则或引擎实现；进入专业模式会保留当前棋子，切回全自动会清空棋局并重新选择执棋方。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
    }
}

@Composable
fun MatchTierSheetContent(
    tier: AnalysisTier,
    onTierChange: (AnalysisTier) -> Unit,
    onDone: () -> Unit,
) {
    TierBudgetDetailContent(
        tier = tier,
        onTierChange = onTierChange,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun MatchClearConfirmContent(
    controller: MatchController,
    onDone: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "将清空当前 ${ui.stoneCount} 颗棋子，并保留 ${ui.cols}×${ui.rows} 棋盘尺寸、分析方（${GameState.colorName(ui.proAnalyzeColor)}）与档位（${ui.proTier.label}）设置。",
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        MatchBanner(
            text = "清空后不可撤销；如需保留局部棋形，可改用「悔棋一手」或长按单颗棋子移除。",
            tone = BannerTone.WARNING,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PaperSecondaryButton(
                text = "取消",
                onClick = onDone,
                modifier = Modifier.weight(1f),
            )
            PaperPrimaryButton(
                text = "清空",
                onClick = {
                    controller.confirmClearProBoard()
                    onDone()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun MatchSwitchAutoConfirmContent(
    controller: MatchController,
    onDone: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "全自动模式需要按黑白交替记录对方落子并让 AI 自动应手。切回会清空当前 ${ui.stoneCount} 手棋局，并重新选择 AI 执黑或执白。",
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        MatchBanner(
            text = "此操作不会修改引擎、模型或设置；只是开始一局新的全自动对局。",
            tone = BannerTone.ACCENT,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PaperSecondaryButton(
                text = "取消",
                onClick = onDone,
                modifier = Modifier.weight(1f),
            )
            PaperPrimaryButton(
                text = "清空并切换",
                onClick = {
                    controller.enterAutoMode(clearExisting = true)
                    onDone()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ---------------------------------------------------------------- 离线引擎准备

@Composable
fun MatchEngineSheetContent(
    controller: MatchController,
    onOpenModels: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        if (ui.engineDownloading) {
            Text(
                text = "正在准备引擎资源",
                style = PaperTheme.type.section,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(8.dp))
            SheetProgressBar(
                fraction = if (ui.engineDownloadPercent > 0) ui.engineDownloadPercent / 100f else 0.12f,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = ui.engineDownloadMessage.ifBlank { "正在连接服务器…" },
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(14.dp))
            PaperSecondaryButton(
                text = "取消下载",
                onClick = { controller.cancelEngineDownload() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "下载完成后会执行 SHA-256 完整性校验；取消不会破坏已有棋局。",
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
            return@Column
        }

        if (ui.engineReady) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.accentSoft, RoundedCornerShape(18.dp))
                    .border(1.dp, colors.accent.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
                    .padding(14.dp),
            ) {
                Column {
                    Text(
                        text = "离线引擎已就绪",
                        style = PaperTheme.type.section,
                        color = colors.onAccentSoft,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Rapfi 0.44.01 · Freestyle（无禁手）",
                        style = PaperTheme.type.body,
                        color = colors.onAccentSoft,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "资源：config.toml + 基础模型 + freestyle NNUE 权重，保存在本机 files/rapfi。\n仅首次下载需要联网，之后完全离线，无需账号或登录。\n5–22 路整盘精确分析；超过 22 路自动用最多 4 个 22×22 重叠窗口分段分析，落点始终限制在实际棋盘内。",
                style = PaperTheme.type.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
                color = colors.textSecondary,
            )
            if (ui.engineDownloadError != null) {
                Spacer(Modifier.height(10.dp))
                MatchBanner("下载失败：${ui.engineDownloadError}\n请检查网络后重试，或使用内置备用资源。", BannerTone.DANGER)
            }
            Spacer(Modifier.height(14.dp))
            PaperPrimaryButton(
                text = "前往模型与引擎管理",
                onClick = onOpenModels,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = PaperIconKind.MODELS,
            )
            Spacer(Modifier.height(8.dp))
            PaperSecondaryButton(
                text = "重新下载并校验",
                onClick = { controller.startEngineDownload() },
                modifier = Modifier.fillMaxWidth(),
            )
            return@Column
        }

        Text(
            text = "首次使用需要下载 Rapfi 专业五子棋引擎资源（约 9.18 MB）。\n下载完成后保存在手机本地，之后断网也能自动算棋，无需账号或登录。",
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperStatusPill("约 9.18 MB", PaperStatusTone.ACCENT)
            PaperStatusPill("SHA-256 校验", PaperStatusTone.SUCCESS)
        }
        if (ui.engineDownloadError != null) {
            Spacer(Modifier.height(10.dp))
            MatchBanner(
                text = "下载失败：${ui.engineDownloadError}\n请检查网络后重试；也可以使用安装包内置的备用引擎资源（同样完整、可离线使用）。",
                tone = BannerTone.DANGER,
            )
        }
        Spacer(Modifier.height(14.dp))
        PaperPrimaryButton(
            text = if (ui.engineDownloadError != null) "重试下载" else "开始下载",
            onClick = { controller.startEngineDownload() },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        PaperSecondaryButton(
            text = "使用内置备用资源",
            onClick = { controller.installBundledFallback() },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        PaperSecondaryButton(
            text = "前往模型页",
            onClick = onOpenModels,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = PaperIconKind.MODELS,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "内置备用资源随安装包提供；若网络下载失败可选择它。三引擎二进制随 APK 提供，本地语言模型需在模型页手动下载并校验。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun SheetProgressBar(fraction: Float) {
    val colors = PaperTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(colors.hairline, PaperRadii.pill),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0.03f, 1f))
                .height(6.dp)
                .background(colors.accent, PaperRadii.pill),
        )
    }
}

// ---------------------------------------------------------------- 对局说明

@Composable
fun MatchHelpContent(onOpenPrivacy: () -> Unit) {
    val colors = PaperTheme.colors
    val sectionTitle = Material3SectionStyle()
    Column(modifier = Modifier.fillMaxWidth()) {
        Text("双模式", style = sectionTitle, color = colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            "顶部可在「AI 代脑」与「专业分析」之间切换。\n\n全自动代脑：开局先选择 AI 执黑（可自动开局，或由你指定黑棋首手）或 AI 执白（后手，你先录入对手黑棋）。之后只点纸上对手落子位置，系统自动处理棋子颜色和 AI 回合，不需要切换黑白。暖杏色细环、中心点与「推荐」标签就是 AI 落子位置；「悔棋」一次撤回最近一轮。\n\n专业分析：自由录入黑白（可切换分析方 / 下一手录入颜色，长按棋子移除），用横向滑杆选择低、中、高、极高或 Ultra Max 档位；点「开始分析」调用 Rapfi 与兼容的 PentaZen / blupig，并给出最多 3 个候选、引擎指标、威胁与未校准胜率区间。",
            style = PaperTheme.type.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        Text("棋盘与交互", style = sectionTitle, color = colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            "尺寸 5–40，列与行可独立设置（支持矩形）；修改尺寸会先确认清空，避免旧棋子坐标错乱。\n大棋盘可双指缩放、放大后单指拖动，右下角「适应」复位；密集棋盘建议先放大再落子。长按已有棋子可移除纠错，继续时自动切到相反颜色。\n当前棋局、执棋方、模式与缩放状态在页面切换、旋转和返回前台时保留。",
            style = PaperTheme.type.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        Text("离线引擎与本地模型", style = sectionTitle, color = colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            "三引擎二进制随 APK 提供；Rapfi 资源首次需下载（约 9.18 MB，支持内置备用资源与 SHA-256 校验），之后完全离线。本地语言模型需在「模型」页手动下载并校验。\n\n事实边界：胜率尚未完成目标机型校准，只显示「未校准估算·低可信度」，平局概率不伪造；PentaZen 仅支持 15×15 标准交替局面，blupig 仅支持 15–20 路正方形，不兼容时会跳过并写明原因；Rapfi 超 22 路为最多 4 个重叠窗口分段分析。",
            style = PaperTheme.type.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        Text("完整页面入口", style = sectionTitle, color = colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            "「问棋」提供基于当前棋局和引擎结果的本地 AI 多轮问答；「分析」页提供完整战局分析、AI 教练与整盘复盘；「模型」页管理引擎资源与三个本地语言模型；「设置」页管理外观、默认档位、资源调度与数据。",
            style = PaperTheme.type.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(14.dp))
        PaperSecondaryButton(
            text = "隐私、数据承诺与开源许可",
            onClick = onOpenPrivacy,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = PaperIconKind.SHIELD,
        )
    }
}

@Composable
private fun Material3SectionStyle(): TextStyle =
    PaperTheme.type.section.copy(fontSize = 15.sp, lineHeight = 21.sp)

// ---------------------------------------------------------------- 通用行 / 标记 / 横幅

@Composable
private fun MatchOptionRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surfaceMuted.copy(alpha = 0.55f), shape)
            .border(1.dp, if (selected) colors.accent.copy(alpha = 0.46f) else colors.hairline, shape)
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .border(1.6.dp, if (selected) colors.accent else colors.textTertiary.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .background(colors.accent, CircleShape),
                )
            }
        }
    }
}

private enum class BannerTone { WARNING, ACCENT, DANGER }

@Composable
private fun MatchBanner(text: String, tone: BannerTone) {
    val colors = PaperTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val bg = when (tone) {
        BannerTone.WARNING -> colors.warning.copy(alpha = 0.11f)
        BannerTone.ACCENT -> colors.accentSoft.copy(alpha = 0.75f)
        BannerTone.DANGER -> colors.dangerSoft
    }
    val border = when (tone) {
        BannerTone.WARNING -> colors.warning.copy(alpha = 0.28f)
        BannerTone.ACCENT -> colors.accent.copy(alpha = 0.22f)
        BannerTone.DANGER -> colors.danger.copy(alpha = 0.28f)
    }
    val fg = when (tone) {
        BannerTone.WARNING -> colors.warning
        BannerTone.ACCENT -> colors.onAccentSoft
        BannerTone.DANGER -> colors.danger
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, shape)
            .border(1.dp, border, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = PaperTheme.type.caption.copy(lineHeight = 17.sp, fontWeight = FontWeight.Medium),
            color = fg,
        )
    }
}

@Composable
private fun MatchDivider() {
    val colors = PaperTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.hairline),
    )
}