package com.papergomoku.v3.glass

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.papergomoku.v3.liquid.liquidDeepContainerColor
import com.papergomoku.v3.liquid.liquidGlass
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperTheme
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass

/**
 * 玻璃渲染能力分级（与 DESIGN.md §3.5 对齐）：
 * - API 33+：RenderEffect + AGSL RuntimeShader，完整清透玻璃（折射 + 高光 + 边缘色散 ≤0.015）
 * - API 31–32：只有 RenderEffect，Haze 使用简化光学（模糊 + 色调 + 边缘高光，不宣称实时折射）
 * - API < 31 或用户关闭玻璃：实体表面降级（surface + hairline 描边 + 阴影），不做假模糊
 */
enum class GlassTier {
    FULL_REFRACTION,
    BLUR_APPROX,
    SOLID_FALLBACK,
}

enum class GlassKind {
    CLEAR,
    TINTED,
}

fun glassTierFor(sdkInt: Int, mode: GlassMode): GlassTier = when {
    mode == GlassMode.OFF -> GlassTier.SOLID_FALLBACK
    sdkInt >= 33 -> GlassTier.FULL_REFRACTION
    sdkInt >= 31 -> GlassTier.BLUR_APPROX
    else -> GlassTier.SOLID_FALLBACK
}

@Composable
fun rememberGlassTier(mode: GlassMode = PaperTheme.glassMode): GlassTier {
    val sdk = Build.VERSION.SDK_INT
    return remember(sdk, mode) { glassTierFor(sdk, mode) }
}

val LocalPaperHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * 「晴纸墨青」玻璃样式：主材质为 Haze Glass Clear（清透、边缘折射、细高光、极低色散），
 * 弹层/菜单使用 Tinted；所有色散与折射参数都受控，禁止明显 RGB 分离。
 */
@Composable
fun rememberPaperGlassStyle(
    kind: GlassKind,
    tier: GlassTier,
    mode: GlassMode,
    shape: RoundedCornerShape,
): GlassStyle? {
    val dark = PaperTheme.isDark
    val colors = PaperTheme.colors
    if (tier == GlassTier.SOLID_FALLBACK) return null
    val full = tier == GlassTier.FULL_REFRACTION
    val balanced = mode == GlassMode.BALANCED
    return remember(kind, tier, mode, dark, colors, shape) {
        when (kind) {
            GlassKind.CLEAR -> GlassStyle.clear.then {
                shape(shape)
                tint(
                    if (dark) Color(0xFF1A2622).copy(alpha = 0.46f)
                    else Color.White.copy(alpha = 0.58f)
                )
                optics(
                    GlassOptics.clear.copy(
                        // DESIGN.md §3.5：清透玻璃 22–28dp 背景模糊 + 边缘折射；
                        // 均衡档降低采样质量与模糊半径，完整档保留全部折射与高光细节。
                        blurRadius = OpticalSizeValue.Fixed(if (balanced) 20.dp else 24.dp),
                        refractionStrength = when {
                            !full -> 0.30f
                            balanced -> 0.48f
                            else -> 0.72f
                        },
                        refractionHeightFraction = if (balanced) 0.26f else 0.30f,
                        refractionDisplacement = if (balanced) 42.dp else 52.dp,
                        refractionDetailIntensity = when {
                            !full -> 0f
                            balanced -> 0.22f
                            else -> 0.55f
                        },
                    )
                )
                specularIntensity(if (dark) 0.46f else 0.62f)
                chromaticAberrationStrength(if (full && !balanced) 0.012f else 0f)
                ambientResponse(if (dark) 0.14f else 0.18f)
                edgeShadow(Color.Black.copy(alpha = if (dark) 0.22f else 0.08f))
                rimHighlight(
                    intensity = if (dark) 0.55f else 0.92f,
                    width = 1.dp,
                    sides = 0.35f,
                )
                edgeOutline(
                    color = Color.Black.copy(alpha = if (dark) 0.35f else 0.16f),
                    width = 0.75.dp,
                    topAndBottomStrength = 0.25f,
                )
            }
            GlassKind.TINTED -> GlassStyle.regular.then {
                shape(shape)
                tint(
                    if (dark) colors.surface.copy(alpha = 0.72f)
                    else Color.White.copy(alpha = 0.68f)
                )
                optics(
                    GlassOptics.regular.copy(
                        blurRadius = OpticalSizeValue.Fixed(if (balanced) 24.dp else 28.dp),
                        refractionStrength = when {
                            !full -> 0.18f
                            balanced -> 0.24f
                            else -> 0.34f
                        },
                        refractionDetailIntensity = 0f,
                        refractionDisplacement = 28.dp,
                    )
                )
                specularIntensity(if (dark) 0.38f else 0.54f)
                chromaticAberrationStrength(0f)
                rimHighlight(if (dark) 0.58f else 0.86f, 1.dp, 0.28f)
                edgeOutline(
                    color = Color.Black.copy(alpha = if (dark) 0.38f else 0.14f),
                    width = 0.7.dp,
                    topAndBottomStrength = 0.25f,
                )
                edgeShadow(Color.Black.copy(alpha = if (dark) 0.26f else 0.06f))
            }
        }
    }
}

/**
 * 统一玻璃表面。只有传入 HazeState 且设备/设置为玻璃档位时才调用 Haze；否则走实体降级。
 * 玻璃只应用于导航栏、弹层、菜单和悬浮工具栏，不包裹正文或棋盘。
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    kind: GlassKind = GlassKind.CLEAR,
    shape: RoundedCornerShape = PaperRadii.nav,
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState? = LocalPaperHazeState.current,
    @Suppress("UNUSED_PARAMETER") elevation: Dp? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val container = liquidDeepContainerColor()
    Box(
        modifier = modifier.liquidGlass(
            radius = 26.dp,
            containerColor = container,
            blurRadius = if (kind == GlassKind.CLEAR) 8.dp else 10.dp,
            refractionHeight = if (kind == GlassKind.CLEAR) 14.dp else 16.dp,
            refractionAmount = if (kind == GlassKind.CLEAR) 24.dp else 30.dp,
            shadowRadius = if (kind == GlassKind.CLEAR) 18.dp else 24.dp,
            lensEnabled = kind == GlassKind.CLEAR,
            fallbackColor = PaperTheme.colors.surface,
        ),
        content = content,
    )
}
