package com.papergomoku.v3.liquid

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.papergomoku.v3.glass.GlassTier
import com.papergomoku.v3.glass.rememberGlassTier
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.PaperTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 测试与无障碍可用的胶囊实时位置（单位：槽位索引 0..count-1）。 */
val LiquidIndicatorPositionKey = SemanticsPropertyKey<Float>("LiquidIndicatorPosition")
var SemanticsPropertyReceiver.liquidIndicatorPosition: Float
    get() = throw IllegalStateException("read-only")
    set(value) { this[LiquidIndicatorPositionKey] = value }

/**
 * 液态玻璃分段控件：学习底部 LiquidBottomTabs 的连续胶囊模型，
 * 用单个 positionAnim（单位：槽位索引）驱动唯一一颗玻璃胶囊连续移动，
 * 复用 vibrancy / blur / lens / Highlight / Shadow / InnerShadow 与组合 Backdrop 折射。
 *
 * 同时修复了库内 LiquidBottomTabs 的三个同类型隐患：
 * 1. 手势覆盖整个控件（不只当前选中的胶囊宽度），任意选项上都能按住拖动与获得按压高光；
 * 2. 每次点击/拖动只回调一次 onSelect；若业务侧拒绝切换（如二次确认弹窗），胶囊平滑回到原选中项；
 * 3. 纵向滑动优先交给外层页面滚动，press/position 都通过 Animatable 互斥更新，不会卡在放大态。
 */
@Composable
fun LiquidSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val count = options.size
    if (count == 0) return
    val safeSelected = selectedIndex.coerceIn(0, count - 1)
    val colors = PaperTheme.colors
    val dark = PaperTheme.isDark
    val reduceMotion = PaperTheme.reduceMotion
    val accent = colors.accent
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestSelected by rememberUpdatedState(safeSelected)

    val positionAnim = remember { Animatable(safeSelected.toFloat()) }
    val pressAnim = remember { Animatable(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var touchX by remember { mutableFloatStateOf(Float.NaN) }

    val trackHeight = 48.dp
    val horizontalPad = 4.dp
    val verticalPad = 4.dp
    val horizontalPadPx = with(density) { horizontalPad.toPx() }

    val springSpec: SpringSpec<Float> = remember {
        spring(dampingRatio = 0.74f, stiffness = 560f, visibilityThreshold = 0.001f)
    }
    val pressSpring: SpringSpec<Float> = remember {
        spring(dampingRatio = 1f, stiffness = 900f, visibilityThreshold = 0.001f)
    }

    fun commitTarget(index: Int) {
        val target = index.coerceIn(0, count - 1)
        // 已选中的项再次点击不重复回调（避免清盘确认、退出摆棋态等副作用）。
        // 位置只追随外部确认的 selectedIndex：若业务拒绝切换（如待弹确认框），胶囊不往错误项漂移。
        if (target != latestSelected) {
            latestOnSelect(target)
        }
    }

    // 非拖拽位置动画的唯一驱动者；Animatable 自带 MutatorMutex，快速反向切换会自动接续速度。
    LaunchedEffect(safeSelected, reduceMotion, count) {
        if (!isDragging) {
            val target = safeSelected.toFloat()
            if (reduceMotion) {
                positionAnim.snapTo(target)
            } else if (
                positionAnim.targetValue != target ||
                (!positionAnim.isRunning && abs(positionAnim.value - target) > 0.001f)
            ) {
                positionAnim.animateTo(target, springSpec)
            }
        }
    }

    val backdrop = LocalLiquidBackdrop.current
    val glassTier = rememberGlassTier(PaperTheme.glassMode)
    val canGlass = backdrop != null && PaperTheme.glassMode != GlassMode.OFF && glassTier != GlassTier.SOLID_FALLBACK

    val trackSurface = if (dark) Color(0xFF16221E).copy(alpha = 0.40f) else Color(0xFFFFFEFB).copy(alpha = 0.40f)
    val unselectedText = if (dark) Color(0xFFD5E2DC).copy(alpha = 0.72f) else LiquidInk.copy(alpha = 0.64f)
    val selectedText = if (dark) Color(0xFFA8ECC9) else LiquidInk

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(trackHeight)
            .pointerInput(enabled, count) {
                if (!enabled) return@pointerInput
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downId = down.id
                    val downX = down.position.x
                    val downY = down.position.y
                    var dragPos = positionAnim.value
                    var dragging = false
                    var settled = false
                    isDragging = false
                    touchX = downX
                    scope.launch { pressAnim.animateTo(1f, pressSpring) }
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == downId } ?: break
                            if (!change.pressed) {
                                change.consume()
                                val usable = (size.width - horizontalPadPx * 2f).coerceAtLeast(1f)
                                val slotW = usable / count
                                val target = if (dragging) {
                                    dragPos.roundToInt().coerceIn(0, count - 1)
                                } else {
                                    ((change.position.x - horizontalPadPx) / slotW).toInt().coerceIn(0, count - 1)
                                }
                                commitTarget(target)
                                settled = true
                                break
                            }
                            val totalDx = change.position.x - downX
                            val totalDy = change.position.y - downY
                            if (!dragging) {
                                // 外层竖向滚动优先：纵向位移先过 slop 时立即让出，避免拦截页面滚动
                                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                    settled = true
                                    scope.launch {
                                        positionAnim.animateTo(latestSelected.toFloat(), springSpec)
                                    }
                                    break
                                }
                                if (abs(totalDx) > touchSlop) {
                                    dragging = true
                                    isDragging = true
                                    dragPos = positionAnim.value
                                }
                            }
                            if (dragging) {
                                change.consume()
                                val usable = (size.width - horizontalPadPx * 2f).coerceAtLeast(1f)
                                val slotW = usable / count
                                val stepDelta = (change.position.x - change.previousPosition.x) / slotW
                                dragPos = (dragPos + stepDelta).coerceIn(0f, (count - 1).toFloat())
                                val posToApply = dragPos
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    positionAnim.snapTo(posToApply)
                                }
                            }
                            touchX = change.position.x
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } finally {
                        isDragging = false
                        touchX = Float.NaN
                        scope.launch { pressAnim.animateTo(0f, pressSpring) }
                        val target = latestSelected.toFloat()
                        if (!settled || positionAnim.targetValue != target) {
                            scope.launch {
                                positionAnim.animateTo(target, springSpec)
                            }
                        }
                    }
                }
            },
    ) {
        val fullWidthPx = constraints.maxWidth.toFloat()
        val usableWidthPx = (fullWidthPx - horizontalPadPx * 2f).coerceAtLeast(1f)
        val slotWidthPx = usableWidthPx / count
        val slotWidthDp = with(density) { slotWidthPx.toDp() }

        val labels: @Composable RowScope.(Boolean) -> Unit = { hiddenTinted ->
            options.forEachIndexed { index, label ->
                val isSelected = index == safeSelected
                val fg by animateColorAsState(
                    targetValue = if (hiddenTinted) Color.White else if (isSelected) selectedText else unselectedText,
                    animationSpec = tween(if (reduceMotion) 0 else 200),
                    label = "liquidSegmentFg",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) {
                            role = Role.Tab
                            selected = isSelected
                            if (enabled) {
                                onClick(label = "切换到$label") {
                                    commitTarget(index)
                                    true
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = PaperTheme.type.label.copy(
                            fontSize = if (count >= 4 || label.length >= 5) 12.sp else 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (canGlass) {
            backdrop?.let { activeBackdrop ->
                val labelsBackdrop = rememberLayerBackdrop()

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBackdrop(
                            backdrop = activeBackdrop,
                            shape = { Capsule() },
                            effects = {
                                vibrancy()
                                blur(8f.dp.toPx())
                                lens(24f.dp.toPx(), 24f.dp.toPx())
                            },
                            highlight = { Highlight.Default.copy(alpha = 0.58f) },
                            layerBlock = {
                                val progress = pressAnim.value
                                val scale = 1f + ((0.8f.dp.toPx()) / size.width) * progress
                                scaleX = scale
                                scaleY = scale
                            },
                            onDrawSurface = { drawRect(trackSurface) },
                        )
                        .height(trackHeight)
                        .padding(horizontal = horizontalPad, vertical = verticalPad),
                    verticalAlignment = Alignment.CenterVertically,
                ) { labels(false) }

                Row(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(labelsBackdrop)
                        .height(trackHeight)
                        .padding(horizontal = horizontalPad, vertical = verticalPad)
                        .graphicsLayer(colorFilter = ColorFilter.tint(selectedText)),
                    verticalAlignment = Alignment.CenterVertically,
                ) { labels(true) }

                Box(
                    modifier = Modifier
                        .padding(horizontal = horizontalPad, vertical = verticalPad)
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .semantics {
                            this[LiquidIndicatorPositionKey] = positionAnim.value
                        }
                        .testTag("liquid_segmented_indicator")
                        .graphicsLayer {
                            translationX = positionAnim.value * slotWidthPx
                        }
                        .drawBackdrop(
                            backdrop = rememberCombinedBackdrop(activeBackdrop, labelsBackdrop),
                            shape = { Capsule() },
                            effects = {
                                val progress = pressAnim.value
                                val moving = abs(positionAnim.targetValue - positionAnim.value) > 0.02f
                                val lensProgress = (progress + if (moving) 0.22f else 0f).fastCoerceIn(0f, 1f)
                                lens(
                                    10f.dp.toPx() * lensProgress,
                                    14f.dp.toPx() * lensProgress,
                                    chromaticAberration = progress > 0.25f,
                                )
                            },
                            highlight = {
                                Highlight.Default.copy(alpha = 0.58f + 0.42f * pressAnim.value)
                            },
                            shadow = {
                                Shadow(alpha = 0.32f + 0.68f * pressAnim.value)
                            },
                            innerShadow = {
                                InnerShadow(
                                    radius = 8f.dp * pressAnim.value,
                                    alpha = 0.30f + 0.70f * pressAnim.value,
                                )
                            },
                            layerBlock = {
                                val press = pressAnim.value
                                val stretch = ((positionAnim.targetValue - positionAnim.value) * 0.12f)
                                    .coerceIn(-0.16f, 0.16f)
                                val pressScale = 1f + 0.06f * press
                                scaleX = pressScale * (1f + abs(stretch))
                                scaleY = pressScale * (1f - abs(stretch) * 0.35f)
                            },
                            onDrawSurface = {
                                // 与底部 LiquidBottomTabs 一致：极淡墨青底色，不遮盖胶囊下方清晰文字
                                val progress = pressAnim.value
                                drawRect(
                                    Color(0xFF14231F).copy(alpha = 0.055f),
                                    alpha = 1f - progress,
                                )
                            },
                        ),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(trackSurface, Capsule())
                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .semantics {
                            this[LiquidIndicatorPositionKey] = positionAnim.value
                        }
                        .testTag("liquid_segmented_indicator")
                        .graphicsLayer {
                            val press = pressAnim.value
                            translationX = positionAnim.value * slotWidthPx
                            val s = 1f + 0.06f * press
                            scaleX = s
                            scaleY = s
                        }
                        .background(if (dark) colors.surfacePressed else colors.surface, Capsule()),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                verticalAlignment = Alignment.CenterVertically,
            ) { labels(false) }
        }
    }
}
