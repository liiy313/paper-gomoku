package com.papergomoku.model

/** AI 四档强度：时间与深度同时受限，保证四档之间确有强弱差异。 */
enum class Strength(
    val label: String,
    val timeMs: Long,
    val maxDepth: Int,
    val minWindowMs: Long
) {
    EASY("简单", 180L, 4, 120L),
    NORMAL("普通", 550L, 8, 250L),
    STRONG("强力", 1500L, 14, 500L),
    STRONGEST("最强", 3500L, 99, 1100L);

    /** 分段适配时按窗口数均分时间，同时保证每个窗口有最低思考时间。 */
    fun perWindowTimeMs(windowCount: Int): Long {
        val count = windowCount.coerceAtLeast(1)
        return maxOf(minWindowMs, timeMs / count)
    }

    companion object {
        val ALL: List<Strength> = entries.toList()
    }
}

/** 兼容旧存档/旧调用方：旧的四档只用于映射到统一五档，不再作为独立设置来源。 */
fun Strength.toAnalysisTier(): AnalysisTier = when (this) {
    Strength.EASY -> AnalysisTier.INSTANT
    Strength.NORMAL -> AnalysisTier.STANDARD
    Strength.STRONG -> AnalysisTier.HIGH
    Strength.STRONGEST -> AnalysisTier.HIGH
}

/** 给引擎旧字段 Strength 的兼容占位；真实预算由 AnalysisTier.time/depth 覆盖。 */
fun AnalysisTier.toLegacyStrength(): Strength = when (this) {
    AnalysisTier.INSTANT -> Strength.EASY
    AnalysisTier.STANDARD -> Strength.NORMAL
    AnalysisTier.HIGH -> Strength.STRONG
    AnalysisTier.EXTRA_HIGH, AnalysisTier.ULTRA_MAX -> Strength.STRONGEST
}