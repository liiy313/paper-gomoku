package com.papergomoku.v3.theme

import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

object PaperTheme {
    val colors: PaperColors
        @Composable @ReadOnlyComposable get() = LocalPaperColors.current
    val type: PaperTypeScale
        @Composable @ReadOnlyComposable get() = LocalPaperType.current
    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalPaperDark.current
    val glassMode: GlassMode
        @Composable @ReadOnlyComposable get() = LocalPaperGlassMode.current
    val reduceMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalPaperMotionReduced.current
}

@Composable
fun PaperGomokuTheme(
    themeMode: PaperThemeMode = PaperThemeMode.LIGHT,
    glassMode: GlassMode = GlassMode.FULL,
    motionMode: MotionMode = MotionMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        PaperThemeMode.LIGHT -> false
        PaperThemeMode.DARK -> true
        PaperThemeMode.SYSTEM -> systemDark
    }
    val colors = if (dark) PaperPalettes.Dark else PaperPalettes.Light
    val type = remember { PaperTypeScale() }
    val reduceMotion = when (motionMode) {
        MotionMode.REDUCED -> true
        MotionMode.FULL -> false
        MotionMode.SYSTEM -> {
            val scale = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
            scale == 0f
        }
    }

    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.onAccentSoft,
            secondary = colors.accent,
            onSecondary = colors.onAccent,
            background = colors.canvas,
            onBackground = colors.textPrimary,
            surface = colors.surface,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceMuted,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.hairline,
            outlineVariant = colors.hairline,
            error = colors.danger,
            onError = Color.White,
            errorContainer = colors.dangerSoft,
            onErrorContainer = colors.danger,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.onAccentSoft,
            secondary = colors.accent,
            onSecondary = colors.onAccent,
            background = colors.canvas,
            onBackground = colors.textPrimary,
            surface = colors.surface,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceMuted,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.hairline,
            outlineVariant = colors.hairline,
            error = colors.danger,
            onError = Color.White,
            errorContainer = colors.dangerSoft,
            onErrorContainer = colors.danger,
        )
    }

    val shapes = Shapes(
        extraSmall = RoundedCornerShape(10.dp),
        small = PaperRadii.input,
        medium = RoundedCornerShape(20.dp),
        large = PaperRadii.card,
        extraLarge = RoundedCornerShape(28.dp),
    )

    CompositionLocalProvider(
        LocalPaperColors provides colors,
        LocalPaperType provides type,
        LocalPaperDark provides dark,
        LocalPaperGlassMode provides glassMode,
        LocalPaperMotionReduced provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = shapes,
            content = content,
        )
    }
}