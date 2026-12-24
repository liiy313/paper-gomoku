package com.papergomoku.v3.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.catalog.components.LiquidBottomTab
import com.kyant.backdrop.catalog.components.LiquidBottomTabs
import com.papergomoku.v3.glass.GlassTier
import com.papergomoku.v3.glass.rememberGlassTier
import com.papergomoku.v3.liquid.LiquidBlue
import com.papergomoku.v3.liquid.LiquidGlassChip
import com.papergomoku.v3.liquid.LiquidGlassListRow
import com.papergomoku.v3.liquid.LiquidInk
import com.papergomoku.v3.liquid.LocalLiquidBackdrop
import com.papergomoku.v3.liquid.LocalShellBackState
import com.papergomoku.v3.liquid.ShellBackKind
import com.papergomoku.v3.liquid.liquidDeepContainerColor
import com.papergomoku.v3.liquid.liquidGlass
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

/** 底栏与页面安全避让共用的几何参数，避免不同页面各自硬编码导致遮挡。 */
object GlassBottomBarSpec {
    val height: Dp = 54.dp
    val bottomMargin: Dp = 8.dp
    val horizontalMargin: Dp = 20.dp
    /** 页面主内容与底栏之间保留的最小呼吸间距。 */
    val contentGap: Dp = 8.dp
}

data class GlassTab(
    val label: String,
    val icon: PaperIconKind,
)

data class PaperToolbarAction(
    val label: String,
    val icon: PaperIconKind,
    val onClick: () -> Unit,
)

data class PaperMenuItem(
    val label: String,
    val icon: PaperIconKind? = null,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 底部悬浮液态玻璃导航栏：直接复用 Backdrop 官方 LiquidBottomTabs（连续拖拽、胶囊滑轨、按压高光），
 * 使用 Shell 根层唯一的 Backdrop 采样壁纸；GlassMode.OFF 时退回实体底栏。
 */
@Composable
fun GlassBottomBar(
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalLiquidBackdrop.current
    val tier = rememberGlassTier()
    val canGlass = backdrop != null && PaperTheme.glassMode != GlassMode.OFF && tier != GlassTier.SOLID_FALLBACK
    val safeIndex = selectedIndex.coerceIn(0, tabs.lastIndex.coerceAtLeast(0))

    if (canGlass && backdrop != null) {
        LiquidBottomTabs(
            selectedTabIndex = { safeIndex },
            onTabSelected = onSelect,
            backdrop = backdrop,
            tabsCount = tabs.size,
            modifier = modifier,
        ) {
            repeat(tabs.size) { index ->
                val tab = tabs[index]
                val selected = index == safeIndex
                LiquidBottomTab(
                    onClick = { onSelect(index) },
                    modifier = Modifier.semantics { this.selected = selected },
                ) {
                    PaperIcon(
                        kind = tab.icon,
                        modifier = Modifier.size(21.dp),
                        tint = if (selected) LiquidInk else LiquidInk.copy(alpha = 0.60f),
                    )
                    Text(
                        text = tab.label,
                        style = PaperTheme.type.caption.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                        ),
                        color = if (selected) LiquidInk else LiquidInk.copy(alpha = 0.62f),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        return
    }

    val colors = PaperTheme.colors
    Box(
        modifier = modifier
            .height(GlassBottomBarSpec.height)
            .liquidGlass(
                radius = GlassBottomBarSpec.height / 2,
                containerColor = colors.surface.copy(alpha = 0.94f),
                blurRadius = 8.dp,
                shadowRadius = 14.dp,
                lensEnabled = false,
                fallbackColor = colors.surface,
            ),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == safeIndex
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Tab) { onSelect(index) }
                        .semantics { this.selected = selected },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    PaperIcon(tab.icon, Modifier.size(22.dp), tint = if (selected) colors.accent else colors.textSecondary)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        style = PaperTheme.type.caption.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (selected) colors.accent else colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 底部弹层：Liquid Glass 浮动圆角面板 + 真实预测性返回预览。
 * 离场进度完全来自 ShellBackState（系统 BackEvent.touchX / 点击关闭共用），
 * 提交时从当前进度补到 1 再关闭；取消时弹簧回到 0，绝不闪跳。
 */
@Composable
fun PaperBottomSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    subtitle: String? = null,
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState?,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return
    val colors = PaperTheme.colors
    val backState = LocalShellBackState.current
    val scope = rememberCoroutineScope()
    val enter = remember { Animatable(0f) }
    var panelWidth by remember { mutableFloatStateOf(1080f) }

    LaunchedEffect(Unit) {
        backState?.resetIfIdle()
        enter.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 420f))
    }

    fun dismiss() {
        if (backState != null) {
            backState.runProgrammatic(ShellBackKind.SHEET) { onDismiss() }
        } else {
            scope.launch {
                enter.animateTo(0f)
                onDismiss()
            }
        }
    }

    val swipeSign = if (backState?.activeKind == ShellBackKind.SHEET) backState.swipeSign else 1f

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = backState?.currentFor(ShellBackKind.SHEET) ?: 0f
                    val clear = (1f - p).coerceIn(0f, 1f)
                    alpha = 0.30f * clear * clear * enter.value.coerceIn(0f, 1f)
                }
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { dismiss() },
                )
                .semantics { contentDescription = "关闭弹层" },
        )
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val maxSheetHeight = maxHeight * 0.84f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .onSizeChanged { panelWidth = it.width.toFloat().coerceAtLeast(1f) }
                    .graphicsLayer {
                        val p = backState?.currentFor(ShellBackKind.SHEET) ?: 0f
                        val q = (1f - enter.value).coerceIn(0f, 1f)
                        alpha = enter.value.coerceIn(0f, 1f)
                        val scale = 0.985f + 0.015f * enter.value - 0.02f * p
                        scaleX = scale
                        scaleY = scale
                        translationY = 18.dp.toPx() * q
                        translationX = swipeSign * (panelWidth + 24.dp.toPx()) * p
                    }
                    .liquidGlass(
                        radius = 36.dp,
                        containerColor = liquidDeepContainerColor(),
                        blurRadius = 10.dp,
                        refractionHeight = 18.dp,
                        refractionAmount = 40.dp,
                        shadowRadius = 28.dp,
                    )
                    .heightIn(max = maxSheetHeight),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 10.dp, bottom = 16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 40.dp, height = 5.dp)
                            .background(
                                (if (PaperTheme.isDark) Color.White else LiquidInk).copy(alpha = 0.26f),
                                CircleShape,
                            ),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = PaperTheme.type.title,
                                color = colors.textPrimary,
                            )
                            if (subtitle != null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = subtitle,
                                    style = PaperTheme.type.body,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        LiquidGlassChip(
                            label = "关闭",
                            onClick = { dismiss() },
                            height = 38.dp,
                            contentDescription = "关闭",
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        content = content,
                    )
                }
            }
        }
    }
}

/**
 * 玻璃弹出菜单：与底部弹层共享同一个 ShellBackState 和预测性返回动画。
 * 点击遮罩/系统返回/菜单项都走统一的离场动画，取消手势会从当前位置弹簧恢复。
 */
@Composable
fun PaperMenu(
    visible: Boolean,
    onDismiss: () -> Unit,
    items: List<PaperMenuItem>,
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val colors = PaperTheme.colors
    val backState = LocalShellBackState.current
    val scope = rememberCoroutineScope()
    val enter = remember { Animatable(0f) }
    var panelWidth by remember { mutableFloatStateOf(760f) }

    LaunchedEffect(Unit) {
        backState?.resetIfIdle()
        enter.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 420f))
    }

    fun closeWith(after: (() -> Unit)? = null) {
        val action: () -> Unit = {
            onDismiss()
            after?.invoke()
        }
        if (backState != null) {
            backState.runProgrammatic(ShellBackKind.MENU, action)
        } else {
            scope.launch {
                enter.animateTo(0f)
                action()
            }
        }
    }

    val swipeSign = if (backState?.activeKind == ShellBackKind.MENU) backState.swipeSign else 1f

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = backState?.currentFor(ShellBackKind.MENU) ?: 0f
                    val clear = (1f - p).coerceIn(0f, 1f)
                    alpha = 0.24f * clear * clear * enter.value.coerceIn(0f, 1f)
                }
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { closeWith() },
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 72.dp, end = 14.dp)
                .width(252.dp)
                .onSizeChanged { panelWidth = it.width.toFloat().coerceAtLeast(1f) }
                .graphicsLayer {
                    val p = backState?.currentFor(ShellBackKind.MENU) ?: 0f
                    val q = (1f - enter.value).coerceIn(0f, 1f)
                    alpha = enter.value.coerceIn(0f, 1f)
                    val scale = 0.975f + 0.025f * enter.value - 0.03f * p
                    scaleX = scale
                    scaleY = scale
                    translationY = 18.dp.toPx() * q
                    translationX = swipeSign * (panelWidth + 24.dp.toPx()) * p
                }
                .liquidGlass(
                    radius = 30.dp,
                    containerColor = liquidDeepContainerColor(),
                    blurRadius = 9.dp,
                    refractionHeight = 16.dp,
                    refractionAmount = 34.dp,
                    shadowRadius = 24.dp,
                )
                .padding(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { item ->
                    LiquidGlassListRow(
                        title = item.label,
                        subtitle = null,
                        onClick = { closeWith(item.onClick) },
                        leading = if (item.icon != null) {
                            {
                                PaperIcon(
                                    kind = item.icon,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (item.danger) colors.danger else colors.accent,
                                )
                            }
                        } else null,
                    )
                }
            }
        }
    }
}

/**
 * 悬浮玻璃工具栏基础组件：用于页面内 1–3 个快捷动作，不承担主导航职责。
 */
@Composable
fun GlassToolbar(
    actions: List<PaperToolbarAction>,
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    Row(
        modifier = modifier
            .liquidGlass(
                radius = 26.dp,
                containerColor = liquidDeepContainerColor(),
                blurRadius = 7.dp,
                refractionHeight = 10.dp,
                refractionAmount = 18.dp,
                shadowRadius = 14.dp,
            )
            .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEachIndexed { index, action ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(colors.hairline.copy(alpha = 0.85f)),
                )
            }
            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = PaperSpacing.touchTarget)
                    .clip(PaperRadii.pill)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = action.onClick,
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PaperIcon(
                    kind = action.icon,
                    modifier = Modifier.size(17.dp),
                    tint = colors.accent,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = action.label,
                    style = PaperTheme.type.label,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}