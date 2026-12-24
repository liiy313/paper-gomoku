package com.papergomoku.v3.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.papergomoku.v3.liquid.LiquidGlassChip
import com.papergomoku.v3.liquid.liquidCardContainerColor
import com.papergomoku.v3.liquid.liquidDeepContainerColor
import com.papergomoku.v3.liquid.liquidGlass
import com.papergomoku.v3.theme.PaperMotion
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class PaperIconKind {
    MATCH,
    ANALYSIS,
    MODELS,
    SETTINGS,
    MORE,
    CHEVRON,
    CHEVRON_DOWN,
    CHECK,
    CLOSE,
    COACH,
    REVIEW,
    PLAY,
    RESOURCE,
    INFO,
    SHIELD,
    CHAT,
    SEND,
    STOP,
    ADD,
}

@Composable
fun PaperIcon(
    kind: PaperIconKind,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = PaperTheme.colors.textPrimary,
    contentDescription: String? = null,
) {
    val descModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else Modifier
    Canvas(modifier.then(descModifier)) {
        val sc = size.minDimension / 24f
        fun p(x: Float, y: Float) = Offset(x * sc, y * sc)
        val stroke = Stroke(width = 1.9f * sc, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thinStroke = Stroke(width = 1.65f * sc, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            PaperIconKind.MATCH -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(4f, 5f),
                    size = Size(16f * sc, 14f * sc),
                    cornerRadius = CornerRadius(3f * sc, 3f * sc),
                    style = stroke,
                )
                for (x in listOf(9.3f, 14.7f)) drawLine(tint, p(x, 5.8f), p(x, 18.2f), 1.4f * sc, StrokeCap.Round)
                for (y in listOf(9.7f, 14.3f)) drawLine(tint, p(4.8f, y), p(19.2f, y), 1.4f * sc, StrokeCap.Round)
                drawCircle(tint, radius = 2.0f * sc, center = p(12f, 12f))
            }
            PaperIconKind.ANALYSIS -> {
                drawLine(tint, p(4f, 19f), p(20f, 19f), 1.8f * sc, StrokeCap.Round)
                val path = Path().apply {
                    moveTo(4.6f * sc, 14.6f * sc)
                    lineTo(9.2f * sc, 10.2f * sc)
                    lineTo(13.2f * sc, 13.4f * sc)
                    lineTo(19.4f * sc, 6.4f * sc)
                }
                drawPath(path, tint, style = stroke)
                drawCircle(tint, radius = 1.9f * sc, center = p(19.4f, 6.4f))
            }
            PaperIconKind.MODELS -> {
                val path = Path().apply {
                    moveTo(12f * sc, 3.2f * sc)
                    lineTo(19.7f * sc, 7.6f * sc)
                    lineTo(19.7f * sc, 16.4f * sc)
                    lineTo(12f * sc, 20.8f * sc)
                    lineTo(4.3f * sc, 16.4f * sc)
                    lineTo(4.3f * sc, 7.6f * sc)
                    close()
                }
                drawPath(path, tint, style = stroke)
                drawRoundRect(
                    color = tint,
                    topLeft = p(9f, 9f),
                    size = Size(6f * sc, 6f * sc),
                    cornerRadius = CornerRadius(1.4f * sc, 1.4f * sc),
                    style = thinStroke,
                )
            }
            PaperIconKind.SETTINGS -> {
                val gear = Path()
                val teeth = 16
                for (i in 0 until teeth) {
                    val angle = (-90.0 + i * 360.0 / teeth) * PI / 180.0
                    val r = if (i % 2 == 0) 8.0f else 5.9f
                    val x = 12f + cos(angle).toFloat() * r
                    val y = 12f + sin(angle).toFloat() * r
                    if (i == 0) gear.moveTo(x * sc, y * sc) else gear.lineTo(x * sc, y * sc)
                }
                gear.close()
                drawPath(gear, tint, style = stroke)
                drawCircle(tint, radius = 2.7f * sc, center = p(12f, 12f), style = stroke)
            }
            PaperIconKind.MORE -> {
                drawCircle(tint, 1.9f * sc, p(5.8f, 12f))
                drawCircle(tint, 1.9f * sc, p(12f, 12f))
                drawCircle(tint, 1.9f * sc, p(18.2f, 12f))
            }
            PaperIconKind.CHEVRON -> {
                val path = Path().apply {
                    moveTo(9f * sc, 5f * sc)
                    lineTo(16f * sc, 12f * sc)
                    lineTo(9f * sc, 19f * sc)
                }
                drawPath(path, tint, style = stroke)
            }
            PaperIconKind.CHEVRON_DOWN -> {
                val path = Path().apply {
                    moveTo(6f * sc, 9f * sc)
                    lineTo(12f * sc, 15f * sc)
                    lineTo(18f * sc, 9f * sc)
                }
                drawPath(path, tint, style = stroke)
            }
            PaperIconKind.CHECK -> {
                val path = Path().apply {
                    moveTo(5f * sc, 12.4f * sc)
                    lineTo(10f * sc, 17.2f * sc)
                    lineTo(19f * sc, 7f * sc)
                }
                drawPath(path, tint, style = stroke)
            }
            PaperIconKind.CLOSE -> {
                drawLine(tint, p(6f, 6f), p(18f, 18f), 1.9f * sc, StrokeCap.Round)
                drawLine(tint, p(18f, 6f), p(6f, 18f), 1.9f * sc, StrokeCap.Round)
            }
            PaperIconKind.COACH -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(4f, 5f),
                    size = Size(16f * sc, 12f * sc),
                    cornerRadius = CornerRadius(4f * sc, 4f * sc),
                    style = stroke,
                )
                val tail = Path().apply {
                    moveTo(8f * sc, 17f * sc)
                    lineTo(7f * sc, 21f * sc)
                    lineTo(12f * sc, 17f * sc)
                }
                drawPath(tail, tint, style = stroke)
                drawLine(tint, p(8f, 10f), p(16f, 10f), 1.6f * sc, StrokeCap.Round)
                drawLine(tint, p(8f, 13.4f), p(13.6f, 13.4f), 1.6f * sc, StrokeCap.Round)
            }
            PaperIconKind.REVIEW -> {
                drawLine(tint, p(7f, 6f), p(7f, 19f), 1.8f * sc, StrokeCap.Round)
                for (y in listOf(8f, 12f, 16f)) {
                    drawCircle(tint, 1.8f * sc, p(7f, y))
                    drawLine(tint, p(11f, y), p(19f, y), 1.6f * sc, StrokeCap.Round)
                }
            }
            PaperIconKind.PLAY -> {
                val path = Path().apply {
                    moveTo(8.5f * sc, 5.6f * sc)
                    lineTo(19f * sc, 12f * sc)
                    lineTo(8.5f * sc, 18.4f * sc)
                    close()
                }
                drawPath(path, tint, style = stroke)
            }
            PaperIconKind.RESOURCE -> {
                listOf(7f to 15.5f, 12f to 8.5f, 17f to 14f).forEach { (y, knobX) ->
                    drawLine(tint, p(4f, y), p(20f, y), 1.6f * sc, StrokeCap.Round)
                    drawCircle(tint, radius = 2.2f * sc, center = p(knobX, y), style = thinStroke)
                }
            }
            PaperIconKind.INFO -> {
                drawCircle(tint, radius = 8.4f * sc, center = p(12f, 12f), style = stroke)
                drawLine(tint, p(12f, 11f), p(12f, 16.6f), 1.8f * sc, StrokeCap.Round)
                drawCircle(tint, 1.2f * sc, p(12f, 7.6f))
            }
            PaperIconKind.SHIELD -> {
                val path = Path().apply {
                    moveTo(12f * sc, 3f * sc)
                    lineTo(19f * sc, 6f * sc)
                    lineTo(19f * sc, 12f * sc)
                    lineTo(12f * sc, 21f * sc)
                    lineTo(5f * sc, 12f * sc)
                    lineTo(5f * sc, 6f * sc)
                    close()
                }
                drawPath(path, tint, style = stroke)
                val check = Path().apply {
                    moveTo(8.5f * sc, 11.8f * sc)
                    lineTo(11f * sc, 14.4f * sc)
                    lineTo(15.5f * sc, 9.4f * sc)
                }
                drawPath(check, tint, style = thinStroke)
            }
            PaperIconKind.CHAT -> {
                val bubble = Path().apply {
                    moveTo(6f * sc, 4.5f * sc)
                    lineTo(18f * sc, 4.5f * sc)
                    quadraticBezierTo(20.5f * sc, 4.5f * sc, 20.5f * sc, 7f * sc)
                    lineTo(20.5f * sc, 14.5f * sc)
                    quadraticBezierTo(20.5f * sc, 17f * sc, 18f * sc, 17f * sc)
                    lineTo(12.5f * sc, 17f * sc)
                    lineTo(8.2f * sc, 20.8f * sc)
                    lineTo(8.2f * sc, 17f * sc)
                    lineTo(6f * sc, 17f * sc)
                    quadraticBezierTo(3.5f * sc, 17f * sc, 3.5f * sc, 14.5f * sc)
                    lineTo(3.5f * sc, 7f * sc)
                    quadraticBezierTo(3.5f * sc, 4.5f * sc, 6f * sc, 4.5f * sc)
                    close()
                }
                drawPath(bubble, tint, style = stroke)
                for (x in listOf(8.2f, 12f, 15.8f)) drawCircle(tint, 1.25f * sc, p(x, 10.8f))
            }
            PaperIconKind.SEND -> {
                drawLine(tint, p(12f, 19f), p(12f, 5.5f), 2.0f * sc, StrokeCap.Round)
                val path = Path().apply {
                    moveTo(6.5f * sc, 11f * sc)
                    lineTo(12f * sc, 5.5f * sc)
                    lineTo(17.5f * sc, 11f * sc)
                }
                drawPath(path, tint, style = stroke)
            }
            PaperIconKind.STOP -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(7f, 7f),
                    size = Size(10f * sc, 10f * sc),
                    cornerRadius = CornerRadius(2.4f * sc, 2.4f * sc),
                )
            }
            PaperIconKind.ADD -> {
                drawLine(tint, p(12f, 5f), p(12f, 19f), 1.9f * sc, StrokeCap.Round)
                drawLine(tint, p(5f, 12f), p(19f, 12f), 1.9f * sc, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun pressScale(interaction: MutableInteractionSource, enabled: Boolean): Float {
    val pressed by interaction.collectIsPressedAsState()
    val reduce = PaperTheme.reduceMotion
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduce) 0.985f else 1f,
        animationSpec = tween(
            durationMillis = if (pressed) PaperMotion.PRESS_DOWN_MS else PaperMotion.PRESS_UP_MS,
            easing = PaperMotion.PressEase,
        ),
        label = "paperPressScale",
    )
    return if (reduce) 1f else scale
}

@Composable
fun PaperPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: PaperIconKind? = null,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = pressScale(interaction, enabled)
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceMuted
            pressed -> colors.accentPressed
            else -> colors.accent
        },
        animationSpec = tween(PaperMotion.PRESS_DOWN_MS),
        label = "primaryButtonBg",
    )
    val fg = if (enabled) colors.onAccent else colors.textTertiary
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = PaperSpacing.touchTarget)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(bg, PaperRadii.pill)
            .then(if (!enabled) Modifier.border(1.dp, colors.hairline, PaperRadii.pill) else Modifier)
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            PaperIcon(leadingIcon, Modifier.size(19.dp), tint = fg)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = PaperTheme.type.button,
            color = fg,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun PaperSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: PaperIconKind? = null,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = pressScale(interaction, enabled)
    val container = when {
        !enabled -> colors.surfaceMuted.copy(alpha = 0.6f)
        pressed -> colors.surfacePressed
        else -> colors.surface
    }
    val fg = if (enabled) colors.textPrimary else colors.textTertiary
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = PaperSpacing.touchTarget)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(container, PaperRadii.pill)
            .border(1.dp, colors.hairline, PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            PaperIcon(leadingIcon, Modifier.size(19.dp), tint = fg)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = PaperTheme.type.button,
            color = fg,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun PaperConfigPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = PaperSpacing.touchTarget)
            .clip(PaperRadii.pill)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .background(colors.surface, PaperRadii.pill)
                .border(1.dp, colors.hairline, PaperRadii.pill)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = PaperTheme.type.label,
                color = colors.textPrimary,
                maxLines = 1,
            )
            Spacer(Modifier.width(4.dp))
            PaperIcon(PaperIconKind.CHEVRON_DOWN, Modifier.size(14.dp), tint = colors.textSecondary)
        }
    }
}

enum class PaperStatusTone {
    SUCCESS,
    WARNING,
    DANGER,
    ACCENT,
    NEUTRAL,
}

@Composable
fun PaperStatusPill(
    text: String,
    tone: PaperStatusTone = PaperStatusTone.NEUTRAL,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = PaperTheme.colors
    val bg: Color
    val fg: Color
    when (tone) {
        PaperStatusTone.SUCCESS -> {
            bg = colors.success.copy(alpha = 0.13f)
            fg = colors.success
        }
        PaperStatusTone.WARNING -> {
            bg = colors.warning.copy(alpha = 0.14f)
            fg = colors.warning
        }
        PaperStatusTone.DANGER -> {
            bg = colors.dangerSoft
            fg = colors.danger
        }
        PaperStatusTone.ACCENT -> {
            bg = colors.accentSoft
            fg = colors.onAccentSoft
        }
        PaperStatusTone.NEUTRAL -> {
            bg = colors.surfaceMuted
            fg = colors.textSecondary
        }
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = PaperSpacing.touchTarget)
                        .clip(PaperRadii.pill)
                        .clickable(
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = onClick,
                        )
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 30.dp)
                .background(bg, PaperRadii.pill)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(fg),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun PaperSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 全站分段控件统一升级为液态单胶囊连续滑动（保留原签名，11 处调用点同步生效）。
    com.papergomoku.v3.liquid.LiquidSegmentedControl(
        options = options,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        modifier = modifier,
    )
}

@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = PaperRadii.card,
    padding: PaddingValues = PaddingValues(20.dp),
    onClick: (() -> Unit)? = null,
    containerColor: Color? = null,
    showBorder: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = PaperTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, onClick != null)
    val base = modifier
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .background(containerColor ?: colors.surface, shape)
        .then(if (showBorder) Modifier.border(1.dp, colors.hairline, shape) else Modifier)
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                )
            } else Modifier
        )
        .padding(padding)
    Column(modifier = base, content = content)
}

@Composable
fun PaperSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    val colors = PaperTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = PaperTheme.type.section,
            color = colors.textPrimary,
        )
        if (supporting != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = supporting,
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
fun PaperNavigationRow(
    title: String,
    subtitle: String,
    icon: PaperIconKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingText: String? = null,
) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(colors.accentSoft, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                PaperIcon(icon, Modifier.size(22.dp), tint = colors.onAccentSoft)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = PaperTheme.type.body,
                    color = colors.textSecondary,
                )
            }
            if (trailingText != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = trailingText,
                    style = PaperTheme.type.label,
                    color = colors.accent,
                )
            }
            Spacer(Modifier.width(6.dp))
            PaperIcon(PaperIconKind.CHEVRON, Modifier.size(18.dp), tint = colors.textTertiary)
        }
    }
}

@Composable
fun pageBottomContentPadding(): Dp {
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return 96.dp + navInset
}

@Composable
fun PageScaffold(
    modifier: Modifier = Modifier,
    extraBottomPadding: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bottomPadding = pageBottomContentPadding() + extraBottomPadding
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = PaperSpacing.pageHorizontal)
            .padding(top = 16.dp, bottom = bottomPadding),
        content = content,
    )
}