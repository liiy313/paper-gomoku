package com.papergomoku.v3.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.papergomoku.engine.Recommendation
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.analysis.AnalysisSection
import com.papergomoku.v3.analysis.AnalysisUiState
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSecondaryButton
import com.papergomoku.v3.components.PaperSegmentedControl
import com.papergomoku.v3.components.PaperStatusPill
import com.papergomoku.v3.components.PaperStatusTone
import com.papergomoku.v3.components.pageBottomContentPadding
import com.papergomoku.v3.liquid.TierBudgetDetailContent
import com.papergomoku.v3.liquid.codexIndex
import com.papergomoku.v3.liquid.codexIndexToTier
import com.papergomoku.v3.liquid.codexLevelName
import com.papergomoku.v3.liquid.codexTierBudgetText
import com.papergomoku.v3.match.BoardGeometry
import com.papergomoku.v3.match.BoardViewport
import com.papergomoku.v3.match.PaperBoardView
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class AnalysisZoomUi(
    val percent: Int = 100,
    val canZoomIn: Boolean = true,
    val canZoomOut: Boolean = false,
)

/**
 * M3 分析页：在「晴纸墨青」设计系统内整合局面分析、多引擎真实意见、本地模型解释、
 * 棋局复盘与 AI 教练。所有计算委托 V2 既有业务组件，不重写、不改写棋力算法。
 */
@Composable
fun AnalysisPage(
    controller: AnalysisController,
    onOpenTierSheet: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PaperSpacing.pageHorizontal)
                .padding(top = 12.dp, bottom = pageBottomContentPadding()),
        ) {
            PageHeader(
                title = "棋局分析",
                subtitle = "局面研判 · 真实计算",
                trailing = {
                    PaperStatusPill(
                        text = when {
                            ui.busy -> "分析中"
                            ui.reviewBusy -> "复盘中"
                            ui.coachBusy -> "讲解中"
                            ui.engineReady -> "Rapfi 就绪"
                            else -> "Rapfi 待准备"
                        },
                        tone = when {
                            ui.busy || ui.reviewBusy || ui.coachBusy -> PaperStatusTone.ACCENT
                            ui.engineReady -> PaperStatusTone.SUCCESS
                            else -> PaperStatusTone.WARNING
                        },
                    )
                },
            )
            Spacer(Modifier.height(12.dp))

            PaperSegmentedControl(
                options = AnalysisSection.entries.map { it.label },
                selectedIndex = ui.section.ordinal,
                onSelect = { controller.selectSection(AnalysisSection.entries[it]) },
                modifier = Modifier.testTag("analysis_section_segmented"),
            )
            Spacer(Modifier.height(8.dp))

            AnalysisConfigRow(
                ui = ui,
                onToggleSide = {
                    controller.setAnalyzingColor(GameState.opponent(ui.analyzingColor))
                },
                onOpenTier = onOpenTierSheet,
                onToggleEdit = controller::toggleEditing,
            )
            Spacer(Modifier.height(4.dp))

            if (ui.editing) {
                AnalysisEditBar(
                    ui = ui,
                    onColor = controller::setEditColor,
                    onUndo = controller::undoEdit,
                    onClear = controller::clearBoard,
                    onDone = controller::toggleEditing,
                )
                Spacer(Modifier.height(6.dp))
            }

            AnalysisBoardCard(controller = controller, ui = ui)
            Spacer(Modifier.height(8.dp))

            when (ui.section) {
                AnalysisSection.POSITION -> PositionAnalysisSection(
                    controller = controller,
                    ui = ui,
                )
                AnalysisSection.REVIEW -> ReviewAnalysisSection(controller = controller, ui = ui)
                AnalysisSection.COACH -> CoachAnalysisSection(controller = controller, ui = ui)
            }
        }

        AnalysisNoticeSnackbar(
            text = ui.noticeText,
            seq = ui.noticeSeq,
            onClear = { controller.clearNotice(ui.noticeSeq) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 92.dp),
        )

    }
}

/** 分析方、统一档位与摆棋；复位由棋盘底部“适应”承担。 */
@Composable
private fun AnalysisConfigRow(
    ui: AnalysisUiState,
    onToggleSide: () -> Unit,
    onOpenTier: () -> Unit,
    onToggleEdit: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PageConfigChip(
            text = "分析${GameState.colorName(ui.analyzingColor)}",
            onClick = onToggleSide,
            modifier = Modifier.weight(1f),
            description = "切换分析方",
            accent = true,
        )
        PageConfigChip(
            text = "档位 ${ui.tier.label}",
            onClick = onOpenTier,
            modifier = Modifier.weight(1f),
            description = "选择思考档位",
            enabled = !ui.busy,
        )
        PageConfigChip(
            text = if (ui.editing) "完成摆棋" else "摆棋",
            onClick = onToggleEdit,
            modifier = Modifier.weight(1f),
            description = if (ui.editing) "完成摆棋" else "进入摆棋",
            enabled = !ui.busy,
            accent = ui.editing,
        )
    }
}

@Composable
private fun AnalysisEditBar(
    ui: AnalysisUiState,
    onColor: (Int) -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(12.dp),
    ) {
        Text(
            text = "摆棋：点亮空位落子，长按棋子移除；仅修改分析局面，不改对局存档。",
            style = PaperTheme.type.caption,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                PaperSegmentedControl(
                    options = listOf("黑棋", "白棋"),
                    selectedIndex = if (ui.editColor == GameState.BLACK) 0 else 1,
                    onSelect = { onColor(if (it == 0) GameState.BLACK else GameState.WHITE) },
                )
            }
            AnalysisSmallButton("悔棋", onUndo)
            AnalysisSmallButton("清空", onClear)
            AnalysisSmallButton("完成", onDone, accent = true)
        }
    }
}

@Composable
private fun AnalysisSmallButton(
    text: String,
    onClick: () -> Unit,
    accent: Boolean = false,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 44.dp)
            .background(if (accent) colors.accentSoft else colors.surfaceMuted, PaperRadii.pill)
            .border(1.dp, if (accent) colors.accent.copy(alpha = 0.22f) else colors.hairline, PaperRadii.pill)
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = PaperTheme.type.label,
            color = if (accent) colors.onAccentSoft else colors.textPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun AnalysisBoardCard(controller: AnalysisController, ui: AnalysisUiState) {
    val colors = PaperTheme.colors
    val dark = PaperTheme.isDark
    val ratio = BoardGeometry.widthUnits(ui.cols) / BoardGeometry.heightUnits(ui.rows)
    val boardState = controller.boardState()
    var boardViewRef by remember { mutableStateOf<PaperBoardView?>(null) }
    var zoomUi by remember { mutableStateOf(AnalysisZoomUi()) }
    LaunchedEffect(ui.viewportResetSeq) { zoomUi = AnalysisZoomUi() }

    val selectedReviewMove = if (ui.section == AnalysisSection.REVIEW) {
        ui.review?.moves?.firstOrNull { it.index == ui.selectedReviewIndex }
    } else null

    val isReviewPreview = ui.section == AnalysisSection.REVIEW && ui.selectedReviewIndex != null
    val result = ui.result?.takeIf {
        ui.resultMatchesPosition && !isReviewPreview &&
            (ui.section == AnalysisSection.POSITION || ui.section == AnalysisSection.COACH)
    }
    val best = result?.best
    val reviewCandidate = selectedReviewMove?.engineBestX?.let { bx ->
        selectedReviewMove.engineBestY?.let { by ->
            CandidateInfo(
                x = bx,
                y = by,
                rank = 1,
                color = selectedReviewMove.moverColor,
                sources = listOf("Rapfi 历史局面短搜索"),
                evalText = selectedReviewMove.evalText,
                explanation = "引擎在该手落子前的首选",
            )
        }
    }
    val showingCandidates = result?.candidates ?: listOfNotNull(reviewCandidate)
    val recommendation: Recommendation? = when {
        result != null && best != null -> Recommendation(
            x = best.x,
            y = best.y,
            color = result.analyzingColor,
            strength = Strength.STRONGEST,
            elapsedMs = 0L,
            evalText = best.evalText,
            windowCount = 1,
            tiled = false,
            evalScore = best.score,
            depth = best.depth,
            nodes = best.nodes,
        )
        selectedReviewMove != null && reviewCandidate != null -> Recommendation(
            x = reviewCandidate.x,
            y = reviewCandidate.y,
            color = selectedReviewMove.moverColor,
            strength = Strength.EASY,
            elapsedMs = 0L,
            evalText = reviewCandidate.evalText,
            windowCount = 1,
            tiled = false,
        )
        else -> null
    }

    val viewportCallback: (BoardViewport) -> Unit = { vp ->
        zoomUi = AnalysisZoomUi(
            percent = (vp.zoom * 100f).roundToInt(),
            canZoomIn = vp.zoom < BoardGeometry.MAX_ZOOM - 0.01f,
            canZoomOut = vp.zoom > 1.01f,
        )
    }
    val boardDescription = buildString {
        append("分析棋盘，")
        if (ui.cols == ui.rows) append("${ui.cols}×${ui.rows}") else append("${ui.cols} 列 × ${ui.rows} 行")
        append("，当前 ${ui.stoneCount} 颗棋子，分析${GameState.colorName(ui.analyzingColor)}")
        append(if (showingCandidates.isEmpty()) "，无候选标记" else "，显示 ${showingCandidates.size} 个候选落点")
    }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.card,
        padding = PaddingValues(0.dp),
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .semantics { contentDescription = boardDescription },
            factory = { ctx ->
                PaperBoardView(ctx).apply {
                    setTheme(colors, dark)
                    bindState(boardState)
                    onIntersectionTap = { x, y -> controller.onBoardTapped(x, y) }
                    onPrecisionPlace = { x, y -> controller.onPrecisionPlace(x, y) }
                    onStoneLongPress = { x, y -> controller.onStoneLongPressed(x, y) }
                    onViewportChanged = viewportCallback
                    syncResetSeq(ui.viewportResetSeq)
                    syncFocus(ui.focusSeq, ui.focusTarget?.first, ui.focusTarget?.second, ui.focusZoom)
                    contentDescription = boardDescription
                    boardViewRef = this
                }
            },
            update = { view ->
                view.setTheme(colors, dark)
                view.bindState(controller.boardState())
                view.setCandidates(showingCandidates)
                view.setRecommendation(recommendation)
                view.setWinLine(null)
                if (result != null) {
                    view.setThreatMarks(result.threats.mustBlock, result.threats.opponentOpenFourDanger)
                } else {
                    view.setThreatMarks(emptyList(), emptyList())
                }
                if (!ui.editing && selectedReviewMove == null) view.setFocusPoint(null)
                view.syncResetSeq(ui.viewportResetSeq)
                view.syncFocus(ui.focusSeq, ui.focusTarget?.first, ui.focusTarget?.second, ui.focusZoom)
                view.contentDescription = boardDescription
                if (boardViewRef !== view) boardViewRef = view
            },
            onRelease = { view ->
                view.onIntersectionTap = null
                view.onPrecisionPlace = null
                view.onStoneLongPress = null
                view.onViewportChanged = null
                if (boardViewRef === view) boardViewRef = null
            },
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = buildString {
                    append("${ui.stoneCount}手·${ui.cols}×${ui.rows}")
                    if (ui.previewSnapshot != null && ui.selectedReviewIndex != null) {
                        append(" · 复盘${ui.selectedReviewIndex + 1}手")
                    }
                },
                style = PaperTheme.type.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AnalysisZoomButton(
                label = "−",
                description = "缩小分析棋盘",
                enabled = zoomUi.canZoomOut,
                onClick = { boardViewRef?.zoomOut() },
            )
            Text(
                text = "${zoomUi.percent}%",
                style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                color = colors.textTertiary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width(40.dp),
            )
            AnalysisZoomButton(
                label = "+",
                description = "放大分析棋盘",
                enabled = zoomUi.canZoomIn,
                onClick = { boardViewRef?.zoomIn() },
            )
            AnalysisZoomButton(
                label = "适应",
                description = "适应分析棋盘",
                enabled = zoomUi.canZoomOut,
                onClick = { boardViewRef?.resetViewport() },
                wide = true,
            )
        }
    }
}

@Composable
private fun AnalysisZoomButton(
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    wide: Boolean = false,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(width = if (wide) 48.dp else 44.dp, height = 44.dp)
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (wide) {
            Text(
                text = label,
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) colors.accent else colors.textTertiary.copy(alpha = 0.55f),
                maxLines = 1,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .background(if (enabled) colors.surfaceMuted else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = PaperTheme.type.bodyLarge.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 18.sp,
                        lineHeight = 20.sp,
                    ),
                    color = if (enabled) colors.textPrimary else colors.textTertiary.copy(alpha = 0.55f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun AnalysisTierSheetContent(
    ui: AnalysisUiState,
    onSelect: (com.papergomoku.model.AnalysisTier) -> Unit,
) {
    TierBudgetDetailContent(
        tier = ui.tier,
        onTierChange = onSelect,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AnalysisNoticeSnackbar(
    text: String?,
    seq: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    if (text != null) {
        LaunchedEffect(seq) {
            delay(3000L)
            onClear()
        }
    }
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(140)) + slideInVertically(tween(180)) { it / 4 },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 4 },
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .background(colors.textPrimary, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = text ?: "",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                color = colors.canvas,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}