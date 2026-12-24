package com.papergomoku.v3.pages

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.v3.components.GlassBottomBarSpec
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSegmentedControl
import com.papergomoku.v3.components.PaperStatusPill
import com.papergomoku.v3.components.PaperStatusTone
import com.papergomoku.v3.components.pageBottomContentPadding
import com.papergomoku.v3.match.BoardGeometry
import com.papergomoku.v3.match.BoardViewport
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.match.MatchUiState
import com.papergomoku.model.AnalysisTier
import com.papergomoku.v3.chat.HomeInsight
import com.papergomoku.v3.chat.HomeInsightBuilder
import com.papergomoku.v3.chat.HomeInsightItem
import com.papergomoku.v3.liquid.codexLevelName
import com.papergomoku.v3.liquid.liquidDeepContainerColor
import com.papergomoku.v3.liquid.liquidGlass
import com.papergomoku.v3.match.MessageTone
import com.papergomoku.v3.match.PaperBoardView
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

enum class MatchSheet {
    BOARD_SIZE,
    SIDE,
}

private data class ZoomUi(
    val percent: Int = 100,
    val canZoomIn: Boolean = true,
    val canZoomOut: Boolean = false,
)

@Composable
fun MatchPage(
    controller: MatchController,
    codexTier: AnalysisTier,
    onCodexTierChange: (AnalysisTier) -> Unit,
    onOpenChat: () -> Unit = {},
    onOpenSheet: (MatchSheet) -> Unit,
    onOpenModeSheet: () -> Unit,
    onOpenTierWindow: () -> Unit,
    onOpenClearConfirm: () -> Unit,
    onOpenEngineSheet: () -> Unit,
    onOpenAnalysisDetail: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topPadding = 8.dp
    val sectionGap = 6.dp
    // 主视口只到悬浮底栏顶边为止：扣除状态栏、导航栏、底栏本体/下边距及呼吸间距。
    val primaryBottomReserve = GlassBottomBarSpec.height +
        GlassBottomBarSpec.bottomMargin +
        GlassBottomBarSpec.contentGap

    LaunchedEffect(Unit) {
        if (controller.consumeInitialSidePrompt()) onOpenSheet(MatchSheet.SIDE)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val primaryViewportPx = with(density) {
            (maxHeight - statusTop - navBottom - primaryBottomReserve - topPadding)
                .coerceAtLeast(0.dp)
                .roundToPx()
        }
        val gapPx = with(density) { sectionGap.roundToPx() }
        val boardFooterPx = with(density) { (48.dp + 1.dp).roundToPx() }
        val minBoardPx = with(density) { 196.dp.roundToPx() }
        val scrollState = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(scrollState)
                .padding(horizontal = PaperSpacing.pageHorizontal)
                .padding(top = topPadding, bottom = pageBottomContentPadding()),
        ) {
            SubcomposeLayout(modifier = Modifier.fillMaxWidth()) { constraints ->
                val contentWidth = constraints.maxWidth
                val topPlaceable = subcompose("match_top") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MatchHeader(
                            tier = codexTier,
                            proMode = ui.proMode,
                            onOpenTierWindow = onOpenTierWindow,
                            onOpenModeSheet = onOpenModeSheet,
                        )
                        Spacer(Modifier.height(4.dp))
                        MatchMetaRow(
                            ui = ui,
                            onOpenEngineSheet = onOpenEngineSheet,
                            onOpenSheet = onOpenSheet,
                            onOpenModeSheet = onOpenModeSheet,
                        )
                    }
                }.first().measure(Constraints(maxWidth = contentWidth))

                val ratio = BoardGeometry.widthUnits(ui.cols) /
                    BoardGeometry.heightUnits(ui.rows)
                val availableCardPx = primaryViewportPx - topPlaceable.height - gapPx
                val maxWidthForHeight = ((availableCardPx - boardFooterPx).coerceAtLeast(0) * ratio)
                    .roundToInt()
                val boardWidthPx = maxWidthForHeight
                    .coerceAtMost(contentWidth)
                    .coerceAtLeast(minOf(contentWidth, minBoardPx))
                val boardWidthDp = with(density) { boardWidthPx.toDp() }

                val boardPlaceable = subcompose("match_board") {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        MatchBoardCard(
                            controller = controller,
                            ui = ui,
                            modifier = Modifier.width(boardWidthDp),
                        )
                    }
                }.first().measure(Constraints(maxWidth = contentWidth))

                val totalHeight = topPlaceable.height + gapPx + boardPlaceable.height
                layout(contentWidth, totalHeight) {
                    topPlaceable.placeRelative(0, 0)
                    boardPlaceable.placeRelative(0, topPlaceable.height + gapPx)
                }
            }
            Spacer(Modifier.height(8.dp))
            val insight = remember(ui.rev, ui.recommendation, ui.autoBusy, ui.stoneCount, codexTier, ui.winLine) {
                HomeInsightBuilder.build(
                    state = controller.gameState,
                    tier = codexTier,
                    myColor = ui.myColor,
                    recommendation = ui.recommendation,
                    aiBusy = ui.autoBusy,
                )
            }
            HomeAiBar(insight = insight, onOpenChat = onOpenChat)
            Spacer(Modifier.height(8.dp))

            if (ui.proMode) {
                ProEntryCard(
                    ui = ui,
                    onAnalyze = controller::startProAnalysis,
                    onStop = controller::stopProAnalysis,
                    onSetAnalyzeColor = controller::setAnalyzeColor,
                    onSetEntryColor = controller::setEntryColor,
                    onOpenTierSheet = onOpenTierWindow,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MatchActionButton("悔棋一手", controller::undoLastRound, Modifier.weight(1f))
                    MatchActionButton("清空", onOpenClearConfirm, Modifier.weight(0.8f))
                    MatchActionButton("分析详情", onOpenAnalysisDetail, Modifier.weight(1f), accent = true)
                }
                Spacer(Modifier.height(6.dp))
                MatchStatusCard(ui = ui)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiquidIconActionButton(
                        icon = LiquidActionIcon.UNDO,
                        contentDescription = "悔棋一手",
                        onClick = controller::undoLastRound,
                        modifier = Modifier.weight(1f),
                    )
                    LiquidIconActionButton(
                        icon = LiquidActionIcon.NEW_GAME,
                        contentDescription = "新开一局",
                        onClick = { onOpenSheet(MatchSheet.SIDE) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
        }

        MatchNoticeSnackbar(
            text = ui.noticeText,
            seq = ui.noticeSeq,
            onClear = { controller.clearNotice(ui.noticeSeq) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 90.dp),
        )
    }
}

@Composable
private fun MatchHeader(
    tier: AnalysisTier,
    proMode: Boolean,
    onOpenTierWindow: () -> Unit,
    onOpenModeSheet: () -> Unit,
) {
    PageHeader(
        title = "纸上五子棋",
        subtitle = "",
        trailing = { TierHeaderButton(tier = tier, onClick = onOpenTierWindow) },
    )
    Spacer(Modifier.height(10.dp))
    PaperSegmentedControl(
        options = listOf("AI 代脑", "专业分析"),
        selectedIndex = if (proMode) 1 else 0,
        onSelect = { index ->
            if (index != if (proMode) 1 else 0) onOpenModeSheet()
        },
        modifier = Modifier.testTag("home_mode_segmented"),
    )
}

/** 右上角思考档位入口：液态玻璃小胶囊，点击在右上角线性展开选择窗口。 */
@Composable
private fun TierHeaderButton(
    tier: AnalysisTier,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val isMax = tier.ordinal >= AnalysisTier.ULTRA_MAX.ordinal
    val tint = if (isMax) colors.recommend else colors.accent
    Box(
        modifier = Modifier
            .testTag("home_tier_button")
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .liquidGlass(
                radius = 18.dp,
                containerColor = liquidDeepContainerColor(),
                blurRadius = 5.dp,
                refractionHeight = 9.dp,
                refractionAmount = 16.dp,
                shadowRadius = 10.dp,
            )
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = "思考档位：${tier.codexLevelName()}" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Canvas(Modifier.size(14.dp)) {
                val w = size.width
                val h = size.height
                val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                val ys = listOf(h * 0.26f, h * 0.50f, h * 0.74f)
                val knobXs = listOf(w * 0.62f, w * 0.34f, w * 0.68f)
                ys.forEachIndexed { i, y ->
                    drawLine(tint, Offset(w * 0.08f, y), Offset(w * 0.92f, y), stroke.width, StrokeCap.Round)
                    drawCircle(colors.surface, radius = 2.2.dp.toPx(), center = Offset(knobXs[i], y))
                    drawCircle(tint, radius = 2.2.dp.toPx(), center = Offset(knobXs[i], y), style = Stroke(1.3.dp.toPx()))
                }
            }
            Text(
                text = tier.codexLevelName(),
                style = PaperTheme.type.caption.copy(
                    fontSize = if (tier == AnalysisTier.ULTRA_MAX) 10.5.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = if (isMax) colors.onRecommendSoft else colors.textPrimary,
                maxLines = 1,
            )
        }
    }
}

/** 棋盘下方的 AI 长条：常驻在棋盘与操作按钮之间，自动轮播当前局势 / 对方心理 / 胜率，点击进入完整对话。 */
@Composable
private fun HomeAiBar(
    insight: HomeInsight,
    onOpenChat: () -> Unit,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    var index by remember(insight) { mutableIntStateOf(0) }
    LaunchedEffect(insight) {
        index = 0
        while (insight.items.size > 1) {
            delay(2400L)
            index = (index + 1) % insight.items.size
        }
    }
    val item = insight.items.getOrElse(index) { HomeInsightItem("当前局势", "等待棋局数据") }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_ai_bar")
            .liquidGlass(
                radius = 22.dp,
                containerColor = liquidDeepContainerColor(),
                blurRadius = 7.dp,
                refractionHeight = 11.dp,
                refractionAmount = 18.dp,
                shadowRadius = 14.dp,
            )
            .clip(RoundedCornerShape(22.dp))
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onOpenChat,
            )
            .heightIn(min = 58.dp)
            .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)
            .semantics {
                contentDescription = "打开 AI 对话。${item.tag}：${item.text}"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(colors.accentSoft, CircleShape)
                .border(1.dp, colors.accent.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            PaperIcon(PaperIconKind.CHAT, Modifier.size(16.dp), tint = colors.onAccentSoft)
        }
        AnimatedContent(
            targetState = item,
            transitionSpec = {
                (slideInVertically(tween(220)) { it / 3 } + fadeIn(tween(180))) togetherWith
                    (slideOutVertically(tween(160)) { -it / 3 } + fadeOut(tween(120)))
            },
            modifier = Modifier.weight(1f),
            label = "homeAiBarCycle",
        ) { current ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(5.dp).background(colors.recommend, CircleShape))
                    Text(
                        text = current.tag,
                        style = PaperTheme.type.caption.copy(fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
                Text(
                    text = current.text,
                    style = PaperTheme.type.caption.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .background(colors.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            PaperIcon(PaperIconKind.SEND, Modifier.size(14.dp), tint = colors.onAccent)
        }
    }
}

/** 首页与分析页同为三项等宽配置行，避免窄屏任意换行。 */
@Composable
private fun MatchMetaRow(
    ui: MatchUiState,
    onOpenEngineSheet: () -> Unit,
    onOpenSheet: (MatchSheet) -> Unit,
    onOpenModeSheet: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PageConfigChip(
            text = if (ui.engineReady) "Rapfi 就绪" else "Rapfi 待准备",
            onClick = onOpenEngineSheet,
            modifier = Modifier.weight(1f),
            description = "引擎状态与准备",
            showChevron = false,
            dotColor = if (ui.engineReady) PaperTheme.colors.success else PaperTheme.colors.warning,
        )
        PageConfigChip(
            text = "棋盘 ${ui.cols}×${ui.rows}",
            onClick = { onOpenSheet(MatchSheet.BOARD_SIZE) },
            modifier = Modifier.weight(1f),
            description = "选择棋盘尺寸",
        )
        if (ui.proMode) {
            PageConfigChip(
                text = "分析${GameState.colorName(ui.proAnalyzeColor)}",
                onClick = onOpenModeSheet,
                modifier = Modifier.weight(1f),
                description = "切换分析方",
                accent = true,
            )
        } else {
            PageConfigChip(
                text = when (ui.myColor) {
                    GameState.BLACK -> "AI 执黑"
                    GameState.WHITE -> "AI 执白"
                    else -> "选择执棋方"
                },
                onClick = { onOpenSheet(MatchSheet.SIDE) },
                modifier = Modifier.weight(1f),
                description = "重新选择执棋方",
            )
        }
    }
}

@Composable
private fun MatchMetaButton(
    text: String,
    onClick: () -> Unit,
    showChevron: Boolean = true,
    dotColor: Color? = null,
    accent: Boolean = false,
) {
    PageConfigChip(
        text = text,
        onClick = onClick,
        showChevron = showChevron,
        dotColor = dotColor,
        accent = accent,
    )
}

@Composable
private fun MatchBoardCard(
    controller: MatchController,
    ui: MatchUiState,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val dark = PaperTheme.isDark
    val reduceMotion = PaperTheme.reduceMotion
    val ratio = BoardGeometry.widthUnits(ui.cols) / BoardGeometry.heightUnits(ui.rows)
    var boardViewRef by remember { mutableStateOf<PaperBoardView?>(null) }
    val initialViewport = remember { controller.savedViewport }
    var zoomUi by remember {
        mutableStateOf(
            ZoomUi(
                percent = ((initialViewport?.zoom ?: 1f) * 100f).roundToInt(),
                canZoomIn = (initialViewport?.zoom ?: 1f) < BoardGeometry.MAX_ZOOM - 0.01f,
                canZoomOut = (initialViewport?.zoom ?: 1f) > 1.01f,
            ),
        )
    }
    LaunchedEffect(ui.viewportResetSeq) {
        zoomUi = ZoomUi()
    }
    val viewportCallback: (BoardViewport) -> Unit = { vp ->
        controller.onViewportChanged(vp)
        zoomUi = ZoomUi(
            percent = (vp.zoom * 100f).roundToInt(),
            canZoomIn = vp.zoom < BoardGeometry.MAX_ZOOM - 0.01f,
            canZoomOut = vp.zoom > 1.01f,
        )
    }
    val boardDescription = buildString {
        append("五子棋棋盘，")
        if (ui.cols == ui.rows) append("${ui.cols}×${ui.rows}") else append("${ui.cols} 列 × ${ui.rows} 行")
        append("，当前 ${ui.stoneCount} 颗棋子")
    }

    PaperCard(
        modifier = modifier,
        shape = PaperRadii.card,
        padding = PaddingValues(0.dp),
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .semantics { contentDescription = boardDescription },
            factory = { ctx ->
                val saved = controller.savedViewport
                PaperBoardView(ctx).apply {
                    setTheme(colors, dark)
                    bindState(controller.gameState)
                    onIntersectionTap = { x, y -> controller.onBoardTapped(x, y) }
                    onStoneLongPress = { x, y -> controller.onStoneLongPress(x, y) }
                    onViewportChanged = viewportCallback
                    syncResetSeq(ui.viewportResetSeq)
                    if (saved != null) applyViewport(saved)
                    syncFocus(ui.focusSeq, ui.focusTarget?.first, ui.focusTarget?.second)
                    contentDescription = boardDescription
                    boardViewRef = this
                }
            },
            update = { view ->
                view.setTheme(colors, dark)
                view.bindState(controller.gameState)
                view.setRecommendation(ui.recommendation)
                view.setWinLine(ui.winLine)
                view.setCandidates(if (ui.proMode) ui.candidates else emptyList())
                view.setThreatMarks(
                    if (ui.proMode) ui.mustBlock else emptyList(),
                    if (ui.proMode) ui.dangerPoints else emptyList(),
                )
                if (!ui.proMode) view.setFocusPoint(null)
                view.syncResetSeq(ui.viewportResetSeq)
                view.syncFocus(ui.focusSeq, ui.focusTarget?.first, ui.focusTarget?.second)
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
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 12.dp, end = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val fontScale = LocalDensity.current.fontScale
            // 棋盘缩窄或系统大字体时让出左侧手数文案，优先保证缩放控件完整且不溢出卡片。
            val compactZoomBar = maxWidth < 246.dp || fontScale > 1.25f
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compactZoomBar) {
                    Spacer(Modifier.weight(1f))
                } else {
                    Text(
                        text = "第 ${ui.stoneCount} 手",
                        modifier = Modifier.weight(1f),
                        style = PaperTheme.type.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ZoomControlButton(
                    label = "−",
                    description = "缩小棋盘",
                    enabled = zoomUi.canZoomOut,
                    onClick = { boardViewRef?.zoomOut() },
                )
                Text(
                    text = "${zoomUi.percent}%",
                    style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                    color = colors.textTertiary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 40.dp),
                )
                ZoomControlButton(
                    label = "+",
                    description = "放大棋盘",
                    enabled = zoomUi.canZoomIn,
                    onClick = { boardViewRef?.zoomIn() },
                )
                ZoomControlButton(
                    label = "适应",
                    description = "适应棋盘",
                    enabled = zoomUi.canZoomOut,
                    onClick = { boardViewRef?.resetViewport() },
                    wide = true,
                )
            }
        }
    }
}

@Composable
private fun ZoomControlButton(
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
private fun ProEntryCard(
    ui: MatchUiState,
    onAnalyze: () -> Unit,
    onStop: () -> Unit,
    onSetAnalyzeColor: (Int) -> Unit,
    onSetEntryColor: (Int) -> Unit,
    onOpenTierSheet: () -> Unit,
) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("分析方", style = PaperTheme.type.caption, color = colors.textSecondary)
                Spacer(Modifier.height(4.dp))
                com.papergomoku.v3.components.PaperSegmentedControl(
                    options = listOf("黑棋", "白棋"),
                    selectedIndex = if (ui.proAnalyzeColor == GameState.BLACK) 0 else 1,
                    onSelect = { onSetAnalyzeColor(if (it == 0) GameState.BLACK else GameState.WHITE) },
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("下一手录入", style = PaperTheme.type.caption, color = colors.textSecondary)
                Spacer(Modifier.height(4.dp))
                com.papergomoku.v3.components.PaperSegmentedControl(
                    options = listOf("黑棋", "白棋"),
                    selectedIndex = if (ui.proEntryColor == GameState.BLACK) 0 else 1,
                    onSelect = { onSetEntryColor(if (it == 0) GameState.BLACK else GameState.WHITE) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                MatchMetaButton(
                    text = "档位 ${ui.proTier.label}",
                    onClick = onOpenTierSheet,
                )
            }
            PaperPrimaryButton(
                text = if (ui.proBusy) "停止并保留" else "开始分析",
                onClick = if (ui.proBusy) onStop else onAnalyze,
                modifier = Modifier.weight(1f),
                leadingIcon = if (ui.proBusy) null else PaperIconKind.PLAY,
            )
        }
    }
}

@Composable
private fun MatchStatusCard(ui: MatchUiState) {
    val colors = PaperTheme.colors
    val toneColor = when (ui.tone) {
        MessageTone.ACCENT -> colors.accent
        MessageTone.WARNING -> colors.warning
        MessageTone.DANGER -> colors.danger
        MessageTone.NEUTRAL -> colors.textSecondary
    }
    val highlight = ui.recommendation != null || ui.winLine != null || ui.proBusy
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .background(if (highlight) colors.recommend.copy(alpha = 0.10f) else colors.surfaceMuted, CircleShape)
                    .border(
                        1.dp,
                        if (highlight) colors.recommend.copy(alpha = 0.30f) else colors.hairline,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .border(1.5.dp, if (highlight) colors.recommend else colors.textTertiary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(if (highlight) colors.recommend else colors.textTertiary, CircleShape),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                // 标题、摘要、引擎元信息分行占满整行，避免窄屏下标题或来源被提前截断。
                Text(
                    text = ui.recommendationTitle,
                    style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = ui.summaryLine,
                    style = PaperTheme.type.label,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!ui.recommendationMeta.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = ui.recommendationMeta,
                        style = PaperTheme.type.caption,
                        color = colors.textTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (ui.resultText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = ui.resultText,
                style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
                color = if (ui.tone == MessageTone.NEUTRAL) colors.textSecondary else toneColor,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (ui.autoBusy) {
            Spacer(Modifier.height(6.dp))
            AutoBusyRow(ui = ui)
        }
        if (ui.proMode && ui.proBusy) {
            Spacer(Modifier.height(6.dp))
            val fraction = if (ui.proTotalSteps > 0) {
                (ui.proStep.toFloat() / ui.proTotalSteps.toFloat()).coerceIn(0.06f, 1f)
            } else {
                0.16f
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .background(colors.hairline, PaperRadii.pill),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(3.dp)
                            .background(colors.accent, PaperRadii.pill),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (ui.proTotalSteps > 0) "${ui.proStep}/${ui.proTotalSteps}" else "计算中",
                    style = PaperTheme.type.caption,
                    color = colors.accent,
                )
            }
        }
        if (ui.proMode && !ui.proBusy && ui.liveReviewText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = ui.liveReviewText,
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AutoBusyRow(ui: MatchUiState) {
    val colors = PaperTheme.colors
    var elapsedSec by remember(ui.autoStartedAtMs) {
        mutableStateOf(0f)
    }
    LaunchedEffect(ui.autoBusy, ui.autoStartedAtMs) {
        val start = ui.autoStartedAtMs ?: return@LaunchedEffect
        while (ui.autoBusy) {
            elapsedSec = ((SystemClock.elapsedRealtime() - start).coerceAtLeast(0L)) / 1000f
            delay(120L)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(3.dp)
                .background(colors.hairline, PaperRadii.pill),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.22f)
                    .height(3.dp)
                    .background(colors.accent, PaperRadii.pill),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "计算中 · %.1fs".format(elapsedSec),
            style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
            color = colors.accent,
            maxLines = 1,
        )
    }
}

private enum class LiquidActionIcon { UNDO, NEW_GAME }

/** 首页两枚纯图标液态玻璃按钮：保留按压折射/高光，但不显示任何文字，靠语义标签保证无障碍可读。 */
@Composable
private fun LiquidIconActionButton(
    icon: LiquidActionIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .testTag(if (icon == LiquidActionIcon.UNDO) "home_undo_button" else "home_new_game_button")
            .height(50.dp)
            .liquidGlass(
                radius = 25.dp,
                containerColor = liquidDeepContainerColor(),
                blurRadius = 7.dp,
                refractionHeight = 11.dp,
                refractionAmount = 18.dp,
                shadowRadius = 14.dp,
            )
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val sc = size.minDimension / 24f
            fun p(x: Float, y: Float) = Offset(x * sc, y * sc)
            val stroke = Stroke(width = 2.0f * sc, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val tint = colors.textPrimary
            when (icon) {
                LiquidActionIcon.UNDO -> {
                    val head = Path().apply {
                        moveTo(9.0f * sc, 5.2f * sc)
                        lineTo(4.2f * sc, 10.0f * sc)
                        lineTo(9.0f * sc, 14.8f * sc)
                    }
                    drawPath(head, tint, style = stroke)
                    val curve = Path().apply {
                        moveTo(4.9f * sc, 10.0f * sc)
                        cubicTo(8.8f * sc, 5.4f * sc, 16.8f * sc, 5.0f * sc, 19.4f * sc, 11.2f * sc)
                        cubicTo(20.4f * sc, 13.8f * sc, 19.6f * sc, 16.8f * sc, 17.0f * sc, 19.0f * sc)
                    }
                    drawPath(curve, tint, style = stroke)
                }
                LiquidActionIcon.NEW_GAME -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = p(3.5f, 3.5f),
                        size = Size(15f * sc, 15f * sc),
                        cornerRadius = CornerRadius(3.2f * sc, 3.2f * sc),
                        style = stroke,
                    )
                    for (x in listOf(8.5f, 13.0f)) {
                        drawLine(tint, p(x, 4.2f), p(x, 15.8f), 1.35f * sc, StrokeCap.Round)
                    }
                    for (y in listOf(8.5f, 13.0f)) {
                        drawLine(tint, p(4.2f, y), p(15.8f, y), 1.35f * sc, StrokeCap.Round)
                    }
                    drawCircle(colors.accent, radius = 5.4f * sc, center = p(18.4f, 18.4f))
                    drawLine(Color.White, p(16.0f, 18.4f), p(20.8f, 18.4f), 1.7f * sc, StrokeCap.Round)
                    drawLine(Color.White, p(18.4f, 16.0f), p(18.4f, 20.8f), 1.7f * sc, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun MatchActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = false,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val bg = if (accent) colors.accentSoft else colors.surface
    val fg = when {
        !enabled -> colors.textTertiary
        accent -> colors.onAccentSoft
        else -> colors.textPrimary
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = PaperSpacing.touchTarget)
            .background(bg, PaperRadii.pill)
            .border(1.dp, if (accent) colors.accent.copy(alpha = 0.22f) else colors.hairline, PaperRadii.pill)
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = PaperTheme.type.body.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MatchNoticeSnackbar(
    text: String?,
    seq: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    if (text != null) {
        LaunchedEffect(seq) {
            delay(2800L)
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