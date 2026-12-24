package com.papergomoku.model

/**
 * v2.0 专业分析档位。
 * 每个档位真实改变发给引擎的时间/深度预算、是否运行第二/第三引擎、额外复核以及语言模型参与程度。
 * 时间均为「预算」，不是倒计时动画；引擎提前找到必胜/必防会自然提前返回。
 */
enum class AnalysisTier(
    val label: String,
    val targetHint: String,
    val rapfiPrimaryMs: Long,
    val rapfiAlternativesMs: List<Long>,
    val verifierTimeMs: Long,
    val useSecondEngine: Boolean,
    val useThirdEngine: Boolean,
    val extraValidation: Boolean,
    val llmStage: LlmStage,
    val maxDepth: Int,
    val maxLlmTokens: Int
) {
    INSTANT(
        label = "低",
        targetHint = "约 1 秒",
        rapfiPrimaryMs = 800L,
        rapfiAlternativesMs = listOf(300L, 300L),
        verifierTimeMs = 0L,
        useSecondEngine = false,
        useThirdEngine = false,
        extraValidation = false,
        llmStage = LlmStage.NONE,
        maxDepth = 12,
        maxLlmTokens = 0
    ),
    STANDARD(
        label = "中",
        targetHint = "约 3 秒",
        rapfiPrimaryMs = 2400L,
        rapfiAlternativesMs = listOf(800L, 600L),
        verifierTimeMs = 700L,
        useSecondEngine = true,
        useThirdEngine = true,
        extraValidation = false,
        llmStage = LlmStage.NONE,
        maxDepth = 20,
        maxLlmTokens = 0
    ),
    HIGH(
        label = "高",
        targetHint = "约 5–10 秒",
        rapfiPrimaryMs = 5200L,
        rapfiAlternativesMs = listOf(1500L, 1200L),
        verifierTimeMs = 1400L,
        useSecondEngine = true,
        useThirdEngine = true,
        extraValidation = true,
        llmStage = LlmStage.PRIMARY_ONLY,
        maxDepth = 32,
        maxLlmTokens = 160
    ),
    EXTRA_HIGH(
        label = "极高",
        targetHint = "约 15–30 秒",
        rapfiPrimaryMs = 15000L,
        rapfiAlternativesMs = listOf(2600L, 2200L),
        verifierTimeMs = 2600L,
        useSecondEngine = true,
        useThirdEngine = true,
        extraValidation = true,
        llmStage = LlmStage.ALL,
        maxDepth = 64,
        maxLlmTokens = 220
    ),
    ULTRA_MAX(
        label = "Ultra Max",
        targetHint = "约 60–120 秒或持续深入",
        rapfiPrimaryMs = 22000L,
        rapfiAlternativesMs = listOf(5000L, 4000L),
        verifierTimeMs = 4500L,
        useSecondEngine = true,
        useThirdEngine = true,
        extraValidation = true,
        llmStage = LlmStage.ALL,
        maxDepth = 99,
        maxLlmTokens = 260
    );

    val needsLlm: Boolean get() = llmStage != LlmStage.NONE
    val estimatedEngineMs: Long
        get() = rapfiPrimaryMs + rapfiAlternativesMs.sum() + if (useSecondEngine || useThirdEngine) verifierTimeMs else 0L

    companion object {
        val ALL: List<AnalysisTier> = entries.toList()
        fun fromName(raw: String?): AnalysisTier =
            entries.firstOrNull { it.name == raw } ?: STANDARD
    }
}

enum class LlmStage { NONE, PRIMARY_ONLY, ALL }