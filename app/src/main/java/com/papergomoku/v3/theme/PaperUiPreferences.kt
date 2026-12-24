package com.papergomoku.v3.theme

import android.content.Context

data class PaperUiPrefs(
    val themeMode: PaperThemeMode = PaperThemeMode.LIGHT,
    val glassMode: GlassMode = GlassMode.FULL,
    val motionMode: MotionMode = MotionMode.SYSTEM,
)

/** V3 UI 基础设置，使用独立 SharedPreferences，不触碰 V2 的 paper_gomoku / paper_gomoku_v2。 */
class PaperUiPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("paper_gomoku_v3_ui", Context.MODE_PRIVATE)

    fun load(): PaperUiPrefs = PaperUiPrefs(
        themeMode = enumOrDefault(prefs.getString(KEY_THEME, null), PaperThemeMode.LIGHT),
        glassMode = enumOrDefault(prefs.getString(KEY_GLASS, null), GlassMode.FULL),
        motionMode = enumOrDefault(prefs.getString(KEY_MOTION, null), MotionMode.SYSTEM),
    )

    fun saveTheme(mode: PaperThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun saveGlass(mode: GlassMode) {
        prefs.edit().putString(KEY_GLASS, mode.name).apply()
    }

    fun saveMotion(mode: MotionMode) {
        prefs.edit().putString(KEY_MOTION, mode.name).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T =
        raw?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: fallback

    private companion object {
        const val KEY_THEME = "theme_mode"
        const val KEY_GLASS = "glass_mode"
        const val KEY_MOTION = "motion_mode"
    }
}