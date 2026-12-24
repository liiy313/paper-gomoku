package com.papergomoku.v3.liquid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.papergomoku.v3.glass.GlassTier
import com.papergomoku.v3.glass.rememberGlassTier
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.PaperTheme

/** 晴纸墨青玻璃调色：暖白透光表面 + 墨青文字，暖杏只作最高档点缀。 */
val LiquidInk = Color(0xFF14231F)
val LiquidInkSoft = Color(0xFF14231F).copy(alpha = 0.64f)
/** 兼容旧调用名：实际为墨青主强调色。 */
val LiquidBlue = Color(0xFF1E5C53)
val LiquidGlassSurface = Color(0xFFFFFEFB).copy(alpha = 0.42f)
val LiquidDeepGlassSurface = Color(0xFFFFFEFB).copy(alpha = 0.62f)
val LiquidDarkGlassSurface = Color(0xFF1A2622).copy(alpha = 0.68f)
val LiquidDarkDeepGlassSurface = Color(0xFF1A2622).copy(alpha = 0.80f)
/** 兼容旧调用名：实际为暖杏点缀色。 */
val LiquidPurple = Color(0xFFC9783D)

/** 唯一的 Backdrop 采样源：根布局里的壁纸层。所有卡片/导航/弹层都从这层取折射素材。 */
val LocalLiquidBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun liquidCardContainerColor(): Color =
    if (PaperTheme.isDark) LiquidDarkGlassSurface else LiquidGlassSurface

@Composable
fun liquidDeepContainerColor(): Color =
    if (PaperTheme.isDark) LiquidDarkDeepGlassSurface else LiquidDeepGlassSurface

/**
 * 正式工程统一的 Liquid Glass 材质入口（Backdrop 2.0.2）：
 * vibrancy + blur + 边缘 lens 折射 + 高光 + 柔和阴影。
 * GlassMode.OFF 或 API <31/无法采样时退回实体表面，保持既有降级契约。
 */
@Composable
fun Modifier.liquidGlass(
    radius: Dp = 26.dp,
    containerColor: Color,
    blurRadius: Dp = 8.dp,
    refractionHeight: Dp = 14.dp,
    refractionAmount: Dp = 22.dp,
    shadowRadius: Dp = 18.dp,
    lensEnabled: Boolean = true,
    fallbackColor: Color = PaperTheme.colors.surface,
): Modifier {
    val backdrop = LocalLiquidBackdrop.current
    val mode = PaperTheme.glassMode
    val tier = rememberGlassTier(mode)
    val dark = PaperTheme.isDark
    val shape = RoundedCornerShape(radius)
    val solid = backdrop == null || mode == GlassMode.OFF || tier == GlassTier.SOLID_FALLBACK
    if (solid) {
        return this
            .shadow(if (dark) 2.dp else 8.dp, shape, clip = false)
            .background(if (dark) fallbackColor else fallbackColor.copy(alpha = 0.94f), shape)
            .border(1.dp, PaperTheme.colors.hairline, shape)
    }
    val balanced = mode == GlassMode.BALANCED
    val bh = if (balanced) blurRadius * 0.75f else blurRadius
    val rh = if (balanced) refractionHeight * 0.7f else refractionHeight
    val ra = if (balanced) refractionAmount * 0.7f else refractionAmount
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { RoundedRectangle(radius) },
        effects = {
            vibrancy()
            blur(bh.toPx())
            if (lensEnabled) {
                lens(rh.toPx(), ra.toPx(), depthEffect = !balanced)
            }
        },
        highlight = { Highlight.Default },
        shadow = {
            Shadow(
                radius = shadowRadius,
                color = Color.Black.copy(alpha = if (dark) 0.28f else 0.10f),
            )
        },
        onDrawSurface = { drawRect(containerColor) },
    ).clip(shape)
}

/** Codex / lab 风格胶囊玻璃按钮（关闭、返回等）。 */
@Composable
fun LiquidGlassChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    height: Dp = 40.dp,
    contentDescription: String? = null,
) {
    val modifierWithSemantics = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else modifier
    Box(
        modifier = modifierWithSemantics
            .liquidGlass(
                radius = height / 2,
                containerColor = if (accent) LiquidBlue.copy(alpha = 0.82f) else liquidDeepContainerColor(),
                blurRadius = 5.dp,
                refractionHeight = 10.dp,
                refractionAmount = 18.dp,
                shadowRadius = 12.dp,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .height(height)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (accent) Color.White else if (PaperTheme.isDark) Color(0xFFF5F9FF) else LiquidInk,
            style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

/** 弹层/菜单内部的小玻璃行，复用统一表面和交互。 */
@Composable
fun LiquidGlassListRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingText: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val foreground = if (PaperTheme.isDark) Color(0xFFF5F9FF) else LiquidInk
    val secondary = foreground.copy(alpha = 0.64f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(
                radius = 22.dp,
                containerColor = if (PaperTheme.isDark) Color(0xFF15263A).copy(alpha = 0.50f)
                else Color(0xFFF8FBFF).copy(alpha = 0.34f),
                blurRadius = 5.dp,
                refractionHeight = 8.dp,
                refractionAmount = 12.dp,
                shadowRadius = 10.dp,
                lensEnabled = false,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 54.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) { leading() }
        }
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = PaperTheme.type.caption,
                    color = secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = PaperTheme.type.title,
                color = foreground.copy(alpha = 0.72f),
            )
        }
    }
}

