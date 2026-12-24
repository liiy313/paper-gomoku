package com.papergomoku.v3.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 「晴纸墨青」完整语义色令牌。浅色为默认，深色逐项独立定义，不通过简单反色得到。 */
@Immutable
data class PaperColors(
    val canvas: Color,
    val canvasTint: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val surfacePressed: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val hairline: Color,
    val accent: Color,
    val accentPressed: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val onAccentSoft: Color,
    val recommend: Color,
    val recommendSoft: Color,
    val onRecommendSoft: Color,
    val lastMove: Color,
    val danger: Color,
    val dangerSoft: Color,
    val success: Color,
    val warning: Color,
    val boardPaper: Color,
    val boardGrid: Color,
    val coordText: Color,
    val blackStone: Color,
    val whiteStone: Color,
    val stoneStroke: Color,
)

object PaperPalettes {
    /** 晴纸墨青浅色：极简暖白纸面 + 墨青强调 + 暖杏推荐点缀。 */
    val Light = PaperColors(
        canvas = Color(0xFFF7F3EA),
        canvasTint = Color(0xFFEFE7D8),
        surface = Color(0xFFFFFEFB),
        surfaceMuted = Color(0xFFF1ECE2),
        surfacePressed = Color(0xFFE8E0D2),
        textPrimary = Color(0xFF14231F),
        textSecondary = Color(0xFF52635C),
        textTertiary = Color(0xFF7F8C85),
        hairline = Color(0x1F14231F),
        accent = Color(0xFF1E5C53),
        accentPressed = Color(0xFF16483F),
        onAccent = Color(0xFFFFFFFF),
        accentSoft = Color(0xFFDFECE7),
        onAccentSoft = Color(0xFF16483F),
        recommend = Color(0xFFC9783D),
        recommendSoft = Color(0xFFF7E4D3),
        onRecommendSoft = Color(0xFF8A4B20),
        lastMove = Color(0xFFD2603A),
        danger = Color(0xFFB64A3E),
        dangerSoft = Color(0xFFF5DFDB),
        success = Color(0xFF2D7A5D),
        warning = Color(0xFFA2671F),
        boardPaper = Color(0xFFFFFDF8),
        boardGrid = Color(0xFFB8B2A4),
        coordText = Color(0xFF837D70),
        blackStone = Color(0xFF13201C),
        whiteStone = Color(0xFFFFFEFB),
        stoneStroke = Color(0xFFCFC8BA),
    )

    /** 晴纸墨青深色：墨绿炭底 + 柔和青绿强调 + 暖杏点缀，逐项独立取值。 */
    val Dark = PaperColors(
        canvas = Color(0xFF0F1614),
        canvasTint = Color(0xFF17211D),
        surface = Color(0xFF18231F),
        surfaceMuted = Color(0xFF202D28),
        surfacePressed = Color(0xFF283A33),
        textPrimary = Color(0xFFF2F5EE),
        textSecondary = Color(0xFFBDCBC3),
        textTertiary = Color(0xFF8A9A92),
        hairline = Color(0x33FFFFFF),
        accent = Color(0xFF7DC5B5),
        accentPressed = Color(0xFF5FB09E),
        onAccent = Color(0xFF0B211C),
        accentSoft = Color(0xFF213C35),
        onAccentSoft = Color(0xFFC3E9DF),
        recommend = Color(0xFFE5A26E),
        recommendSoft = Color(0xFF3B2A1D),
        onRecommendSoft = Color(0xFFF6C9A2),
        lastMove = Color(0xFFFFA279),
        danger = Color(0xFFFF8A7D),
        dangerSoft = Color(0xFF3B211D),
        success = Color(0xFF67C99A),
        warning = Color(0xFFE5B068),
        boardPaper = Color(0xFF17211E),
        boardGrid = Color(0xFF556A60),
        coordText = Color(0xFF98A9A0),
        blackStone = Color(0xFF07100D),
        whiteStone = Color(0xFFF4F7F1),
        stoneStroke = Color(0xFF5B6E65),
    )
}

/** 字号阶梯：display / title / section / bodyLarge / body / label / caption。 */
@Immutable
data class PaperTypeScale(
    val display: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        fontFeatureSettings = "tnum",
    ),
    val title: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 30.sp,
        fontFeatureSettings = "tnum",
    ),
    val section: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = "tnum",
    ),
    val bodyLarge: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = "tnum",
    ),
    val button: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = "tnum",
    ),
    val body: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = "tnum",
    ),
    val label: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    ),
    val caption: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
)

/** 4dp 基础网格与 20dp 页面安全边距。 */
object PaperSpacing {
    val xxs: Dp = 4.dp
    val xs: Dp = 8.dp
    val sm: Dp = 12.dp
    val md: Dp = 16.dp
    val lg: Dp = 20.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp
    val pageHorizontal: Dp = 20.dp
    val touchTarget: Dp = 48.dp
}

object PaperRadii {
    val card: RoundedCornerShape = RoundedCornerShape(24.dp)
    val cardSmall: RoundedCornerShape = RoundedCornerShape(20.dp)
    val input: RoundedCornerShape = RoundedCornerShape(16.dp)
    val sheet: RoundedCornerShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
    val menu: RoundedCornerShape = RoundedCornerShape(22.dp)
    val pill: RoundedCornerShape = RoundedCornerShape(50)
    val nav: RoundedCornerShape = RoundedCornerShape(32.dp)
}

/** 动效令牌。精简模式只保留极短交叉淡入，不执行弹簧与按压缩放。 */
object PaperMotion {
    val PressEase: Easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    val StandardEase: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    const val PRESS_DOWN_MS = 110
    const val PRESS_UP_MS = 220
    const val TAB_FADE_OUT_MS = 140
    const val TAB_FADE_IN_MS = 260
    const val TAB_FADE_IN_DELAY_MS = 60
    const val SUBPAGE_MS = 300
    const val SHEET_MS = 320
    const val NAV_HIDE_MS = 240
    const val REDUCED_MS = 90

    val PressDownSpec = tween<Float>(durationMillis = PRESS_DOWN_MS, easing = PressEase)
    val PressUpSpec = tween<Float>(durationMillis = PRESS_UP_MS, easing = PressEase)

    val NavIndicatorSpring: SpringSpec<Dp> = spring(
        dampingRatio = 0.86f,
        stiffness = Spring.StiffnessMediumLow,
    )
}

enum class PaperThemeMode(val label: String) {
    LIGHT("浅色"),
    SYSTEM("跟随系统"),
    DARK("深色"),
}

enum class GlassMode(val label: String) {
    FULL("完整"),
    BALANCED("均衡"),
    OFF("关闭"),
}

enum class MotionMode(val label: String) {
    SYSTEM("跟随系统"),
    FULL("完整"),
    REDUCED("精简"),
}

val LocalPaperColors = staticCompositionLocalOf { PaperPalettes.Light }
val LocalPaperType = staticCompositionLocalOf { PaperTypeScale() }
val LocalPaperDark = staticCompositionLocalOf { false }
val LocalPaperGlassMode = staticCompositionLocalOf { GlassMode.FULL }
val LocalPaperMotionReduced = staticCompositionLocalOf { false }