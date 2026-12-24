package com.papergomoku.v3.liquid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.testTag as semanticsTestTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.LlmStage
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 五个真实分析档位。内部枚举不变，界面统一使用中文档位与 Ultra Max。 */
val EffortNames = listOf("低", "中", "高", "极高", "Ultra Max")

// 选色：跟随「晴纸墨青」主题令牌。极光由低饱和青蓝/暖杏色场叠加；
// Ultra 的星尘、短尾流星与扩散使用柔和暖珍珠色，不引入脱离整套界面的蓝紫霓虹。
private val TierAuroraTeal = Color(0xFF63B7AA)
private val TierAuroraBlue = Color(0xFF719DCB)
private val TierAuroraApricot = Color(0xFFE1AE7D)
private val TierMeteorPearl = Color(0xFFFFE7BE)
private const val CodexTrackInsetFraction = 0.10f

/** 固定粒子种子：画面可复现，重组时不会整片随机跳动。 */
private fun codexParticleNoise(index: Int, salt: Int): Float {
    val value = sin((index + 1) * 12.9898 + salt * 78.233) * 43758.5453
    return (value - kotlin.math.floor(value)).toFloat()
}

fun AnalysisTier.codexIndex(): Int = ordinal.coerceIn(0, EffortNames.lastIndex)

fun codexIndexToTier(index: Int): AnalysisTier =
    AnalysisTier.entries[index.coerceIn(0, AnalysisTier.entries.lastIndex)]

fun AnalysisTier.codexLevelName(): String = EffortNames[codexIndex()]

/** 次级详情使用的简短事实摘要；所有数字直接取自 AnalysisTier，和编排器使用同一份预算。 */
fun codexTierBudgetText(tier: AnalysisTier): String {
    val engines = when {
        tier.useThirdEngine -> "三引擎协同"
        tier.useSecondEngine -> "双引擎复核"
        else -> "单引擎"
    }
    val validation = if (tier.extraValidation) " + 分歧深搜" else ""
    val llm = when (tier.llmStage) {
        LlmStage.NONE -> "不调用语言模型"
        LlmStage.PRIMARY_ONLY -> "主力模型解释"
        LlmStage.ALL -> "三模型依次参与"
    }
    return "${tier.targetHint} · $engines$validation · $llm"
}

data class TierBudgetFact(val label: String, val value: String)

/** 档位展开后的可核查预算明细（不是装饰文案）。 */
fun tierBudgetFacts(tier: AnalysisTier): List<TierBudgetFact> {
    val depth = if (tier.maxDepth >= 99) "自适应（上限 99）" else "≤ ${tier.maxDepth} 层"
    val verifiers = when {
        !tier.useSecondEngine && !tier.useThirdEngine -> "不启用（只用 Rapfi）"
        tier.useSecondEngine && tier.useThirdEngine ->
            "PentaZen + blupig，各 ${"%.1f".format(java.util.Locale.US, tier.verifierTimeMs / 1000.0)} 秒"
        tier.useSecondEngine -> "PentaZen，${"%.1f".format(java.util.Locale.US, tier.verifierTimeMs / 1000.0)} 秒"
        else -> "blupig，${"%.1f".format(java.util.Locale.US, tier.verifierTimeMs / 1000.0)} 秒"
    }
    val validation = if (tier.extraValidation) "引擎分歧时用 Rapfi 额外深搜复核" else "不做额外分歧深搜"
    val llm = when (tier.llmStage) {
        LlmStage.NONE -> "不调用（0 tokens）"
        LlmStage.PRIMARY_ONLY -> "主力模型最多 ${tier.maxLlmTokens} tokens"
        LlmStage.ALL -> "三个模型依次参与，单次最多 ${tier.maxLlmTokens} tokens"
    }
    val ultra = if (tier == AnalysisTier.ULTRA_MAX) {
        "；完成后再做 2 轮持续深入，每轮 ${"%.1f".format(java.util.Locale.US, (tier.rapfiPrimaryMs * 2 / 3) / 1000.0)} 秒"
    } else ""
    return listOf(
        TierBudgetFact("预计用时", tier.targetHint),
        TierBudgetFact("主力 Rapfi", "${"%.1f".format(java.util.Locale.US, tier.rapfiPrimaryMs / 1000.0)} 秒 · 深度 $depth"),
        TierBudgetFact(
            "候选搜索",
            tier.rapfiAlternativesMs.joinToString(" / ") { "${"%.1f".format(java.util.Locale.US, it / 1000.0)} 秒" }
        ),
        TierBudgetFact("复核引擎", "$verifiers$ultra"),
        TierBudgetFact("额外验证", validation),
        TierBudgetFact("语言模型", llm),
    )
}

/**
 * 原生 Compose 横向五档滑杆：
 * - 按下即跳到触点档位，之后整段手势（包括手指移出轨道）持续跟手；
 * - 经过刻度有轻微触觉反馈，松手弹簧吸附到最近档位；
 * - 不依赖 WebView，不使用假 Fast 开关，档位直接回写同一个 AnalysisTier 状态。
 */
@Composable
fun CodexEffortControl(
    panelScale: Float = 1f,
    sliderHeight: Dp = 52.dp,
    effortLevel: Int,
    onEffortChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tickLabelsClickable: Boolean = true,
    showTickLabels: Boolean = true,
) {
    val level = effortLevel.coerceIn(0, EffortNames.lastIndex)
    Column(modifier.fillMaxWidth()) {
        CodexNativeSlider(
            effortLevel = level,
            onEffortChange = onEffortChange,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(sliderHeight.coerceAtLeast(52.dp))
                .testTag("codex_effort_slider"),
        )
        if (showTickLabels) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EffortNames.forEachIndexed { index, name ->
                    val selected = index == level
                    val tickModifier = if (tickLabelsClickable && enabled) {
                        Modifier
                            .clip(PaperRadii.pill)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (!selected) onEffortChange(index) },
                            )
                            .defaultMinSize(minWidth = 36.dp, minHeight = 34.dp)
                            .semantics {
                                this.selected = selected
                                contentDescription = "思考档位 $name"
                            }
                    } else {
                        Modifier
                            .defaultMinSize(minWidth = 36.dp, minHeight = 34.dp)
                            .semantics {
                                this.selected = selected
                                contentDescription = "思考档位 $name"
                            }
                    }
                    Box(modifier = Modifier.weight(1f).then(tickModifier), contentAlignment = Alignment.Center) {
                        Text(
                            text = name,
                            modifier = if (name == "Ultra Max") Modifier.requiredWidth(68.dp) else Modifier,
                            softWrap = false,
                            style = PaperTheme.type.caption.copy(
                                // Ultra Max 略缩 1sp 是光学补偿，保证长词和中文刻度仍落在同一视觉基线上。
                                fontSize = if (name == "Ultra Max") 11.5.sp else 12.5.sp,
                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                lineHeight = 18.sp,
                            ),
                            color = when {
                                selected && index == EffortNames.lastIndex -> PaperTheme.colors.recommend
                                selected -> PaperTheme.colors.accent
                                else -> PaperTheme.colors.textTertiary
                            },
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodexNativeSlider(
    effortLevel: Int,
    onEffortChange: (Int) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val reduceMotion = PaperTheme.reduceMotion
    val haptics = LocalHapticFeedback.current
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val isDragging = dragValue != null
    val displayValue by animateFloatAsState(
        targetValue = dragValue ?: effortLevel.toFloat(),
        animationSpec = if (dragValue != null || reduceMotion) {
            tween(durationMillis = 0)
        } else {
            spring(dampingRatio = 0.76f, stiffness = 520f, visibilityThreshold = 0.001f)
        },
        label = "codexSliderValue",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isDragging) 1.1f else 1f,
        animationSpec = if (reduceMotion) tween(0) else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "codexThumbScale",
    )
    val isDarkTheme = PaperTheme.isDark
    val highlight = if (effortLevel >= EffortNames.lastIndex) colors.recommend else colors.accent
    val description = "思考档位 ${EffortNames[effortLevel]}"
    val flowTransition = rememberInfiniteTransition(label = "codexTierFlow")
    val flowPhase by flowTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "codexTierFlowPhase",
    )
    val meteorPhase by flowTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1650, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "codexMeteorPhase",
    )
    val ultraBurst = remember { Animatable(1f) }
    var previousLevel by remember { mutableStateOf(effortLevel) }
    LaunchedEffect(effortLevel, reduceMotion) {
        val enteredUltra = effortLevel == EffortNames.lastIndex && previousLevel != EffortNames.lastIndex
        previousLevel = effortLevel
        if (enteredUltra && !reduceMotion) {
            // 与 Codex 参考一致：只在抵达 Ultra 时短促扩散一次，不持续轰炸视觉。
            ultraBurst.snapTo(0f)
            ultraBurst.animateTo(1f, tween(durationMillis = 680, easing = FastOutSlowInEasing))
        } else if (reduceMotion) {
            ultraBurst.snapTo(1f)
        }
    }

    // 手势期间不能用 effortLevel 作为 pointerInput key：每跨一档都会重组并取消正在进行的拖动。
    // 用 rememberUpdatedState 读取最新档位/回调，保证手指移出轨道后仍连续跟手。
    val latestEffort by rememberUpdatedState(effortLevel)
    val latestOnEffortChange by rememberUpdatedState(onEffortChange)
    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                semanticsTestTag = "codex_native_slider"
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = effortLevel.toFloat(),
                    range = 0f..EffortNames.lastIndex.toFloat(),
                    steps = EffortNames.size - 2,
                )
                if (enabled) {
                    setProgress { target ->
                        val next = target.roundToInt().coerceIn(0, EffortNames.lastIndex)
                        if (next != effortLevel) onEffortChange(next)
                        true
                    }
                }
            }
            .pointerInput(enabled, reduceMotion) {
                if (!enabled) return@pointerInput
                // 左右各留 10% 宽度：五个滑块落点与下方五等分文字栏的中心一一对齐。
                fun levelAt(x: Float): Float {
                    val pad = size.width * CodexTrackInsetFraction
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    return ((x - pad) / usable).coerceIn(0f, 1f) * EffortNames.lastIndex
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 从一开始就消费整个手势：父级竖向滚动无法抢走拖动，手指移出细轨道后仍持续跟手。
                    down.consume()
                    val initialLevel = levelAt(down.position.x).roundToInt().coerceIn(0, EffortNames.lastIndex)
                    dragValue = levelAt(down.position.x)
                    var lastEmitted = latestEffort
                    if (initialLevel != lastEmitted) {
                        lastEmitted = initialLevel
                        runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        latestOnEffortChange(initialLevel)
                    }
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        val latest = levelAt(change.position.x)
                        dragValue = latest
                        val nextStable = latest.roundToInt().coerceIn(0, EffortNames.lastIndex)
                        if (nextStable != lastEmitted) {
                            lastEmitted = nextStable
                            runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            latestOnEffortChange(nextStable)
                        }
                        change.consume()
                    }
                    dragValue = null
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = size.width * CodexTrackInsetFraction
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            // 大弹层使用 22dp 轨道与约 30dp 滑钮；紧凑条仍保持较小尺寸。
            // 两端 10% 的落点映射不变，因此放大后仍与五个文字刻度逐一对齐。
            val trackH = (size.height * 0.34f).coerceIn(16.dp.toPx(), 22.dp.toPx())
            val trackTop = centerY - trackH / 2f
            val fraction = (displayValue / EffortNames.lastIndex).coerceIn(0f, 1f)
            val thumbX = pad + usable * fraction
            val radius = trackH * 0.68f * thumbScale
            val ultraAmount = ((displayValue - (EffortNames.lastIndex - 0.70f)) / 0.70f).coerceIn(0f, 1f)

            // 轨道：干净的纸面凹槽，不加白色高光边，也不在轨道内画刻度点。
            drawRoundRect(
                color = colors.surfaceMuted,
                topLeft = Offset(pad, trackTop),
                size = Size(usable, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
            drawRoundRect(
                color = colors.hairline,
                topLeft = Offset(pad, trackTop),
                size = Size(usable, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                style = Stroke(width = 1.dp.toPx()),
            )
            if (ultraAmount > 0.01f) {
                // 顶格才出现一圈很淡的暖杏能量晕，不做生硬霓虹描边。
                drawRoundRect(
                    color = colors.recommend.copy(alpha = 0.11f * ultraAmount),
                    topLeft = Offset(pad - 2.dp.toPx(), trackTop - 2.dp.toPx()),
                    size = Size(usable + 4.dp.toPx(), trackH + 4.dp.toPx()),
                    cornerRadius = CornerRadius(trackH / 2f + 2.dp.toPx()),
                    style = Stroke(width = 5.dp.toPx()),
                )
            }

            // 已填充段：继承开源 Codex 的流动色场、Ultra 星尘与快速粒子；全部裁切在轨道内。
            // 色光完整裁切在轨道内；Ultra 粒子只使用柔光圆头和短尾，不用生硬高光线。
            val fillW = (thumbX - pad).coerceAtLeast(0f)
            if (fillW > 0.5f) {
                val fillStart = lerp(
                    colors.accentPressed,
                    lerp(colors.recommend, Color.Black, 0.18f),
                    ultraAmount,
                )
                val fillEnd = lerp(colors.accent, colors.recommend, ultraAmount)
                val corner = minOf(trackH, fillW) / 2f
                val fillRect = RoundRect(
                    Rect(pad, trackTop, pad + fillW, trackTop + trackH),
                    CornerRadius(corner, corner),
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(fillStart, fillEnd),
                        startX = pad,
                        endX = pad + usable,
                    ),
                    topLeft = Offset(pad, trackTop),
                    size = Size(fillW, trackH),
                    cornerRadius = CornerRadius(corner, corner),
                )
                val phase = if (reduceMotion) 0.35f else flowPhase
                val firstColor = lerp(TierAuroraTeal, TierAuroraApricot, ultraAmount)
                val secondColor = lerp(TierAuroraBlue, colors.recommend, ultraAmount)
                clipPath(Path().apply { addRoundRect(fillRect) }) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(firstColor.copy(alpha = 0.34f + 0.26f * ultraAmount), Color.Transparent),
                            center = Offset(pad + fillW * (0.12f + 0.76f * phase), centerY - trackH * 0.28f),
                            radius = trackH * 2.8f,
                        ),
                        topLeft = Offset(pad, trackTop),
                        size = Size(fillW, trackH),
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(secondColor.copy(alpha = 0.24f + 0.24f * ultraAmount), Color.Transparent),
                            center = Offset(pad + fillW * (0.88f - 0.76f * phase), centerY + trackH * 0.32f),
                            radius = trackH * 2.4f,
                        ),
                        topLeft = Offset(pad, trackTop),
                        size = Size(fillW, trackH),
                    )
                    if (ultraAmount > 0.01f) {
                        // 参考 Codex TrackParticles：少量缓慢漂移的星尘，固定种子避免重组乱跳。
                        for (i in 0 until 10) {
                            val starX = pad + fillW * ((codexParticleNoise(i, 14) + phase * 0.08f) % 1f)
                            val starY = trackTop + trackH * (0.18f + 0.64f * codexParticleNoise(i, 15))
                            val starColor = if (i % 3 == 0) TierAuroraBlue else TierMeteorPearl
                            drawCircle(
                                color = starColor.copy(alpha = (0.16f + 0.34f * codexParticleNoise(i, 16)) * ultraAmount),
                                radius = (0.65f + 0.75f * codexParticleNoise(i, 17)).dp.toPx(),
                                center = Offset(starX, starY),
                            )
                        }
                        if (!reduceMotion) {
                            // FastTrackParticles：六条柔和流星从右向左掠过，圆头短尾而非生硬白线。
                            for (i in 0 until 6) {
                                val travel = (meteorPhase + i.toFloat() / 6f) % 1f
                                val meteorAlpha = sin(travel * PI).toFloat() * 0.74f * ultraAmount
                                val x = pad + fillW * (1.08f - 1.16f * travel)
                                val y = trackTop + trackH * (0.20f + 0.60f * codexParticleNoise(i, 23))
                                val tail = (11f + 15f * codexParticleNoise(i, 24)).dp.toPx()
                                val headColor = if (i % 3 == 0) Color(0xFFD9EDFF) else TierMeteorPearl
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(headColor.copy(alpha = meteorAlpha), Color.Transparent),
                                        startX = x,
                                        endX = x + tail,
                                    ),
                                    start = Offset(x, y),
                                    end = Offset(x + tail, y),
                                    strokeWidth = (1.2f + 1.1f * codexParticleNoise(i, 25)).dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                drawCircle(
                                    color = headColor.copy(alpha = meteorAlpha),
                                    radius = (1.1f + 1.1f * codexParticleNoise(i, 26)).dp.toPx(),
                                    center = Offset(x, y),
                                )
                            }
                        }
                    }
                }
            }

            // 拇指：柔和落影 + 实体圆钮 + 细描边，Ultra 增加缓慢轨道光。
            val shadowCenter = Offset(thumbX, centerY + 1.5.dp.toPx())
            val shadowRadius = radius + 6.dp.toPx()
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = if (isDarkTheme) 0.26f else 0.12f),
                        Color.Transparent,
                    ),
                    center = shadowCenter,
                    radius = shadowRadius,
                ),
                radius = shadowRadius,
                center = shadowCenter,
            )
            val thumbCenter = Offset(thumbX, centerY)
            if (ultraAmount > 0.01f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.recommend.copy(alpha = 0.20f * ultraAmount), Color.Transparent),
                        center = thumbCenter,
                        radius = radius + 15.dp.toPx(),
                    ),
                    radius = radius + 15.dp.toPx(),
                    center = thumbCenter,
                )
            }
            val burst = ultraBurst.value
            if (burst < 1f && ultraAmount > 0.01f) {
                val easedBurst = 1f - (1f - burst) * (1f - burst) * (1f - burst)
                drawCircle(
                    color = colors.recommend.copy(alpha = 0.38f * (1f - burst) * ultraAmount),
                    radius = radius + (7f + 31f * easedBurst).dp.toPx(),
                    center = thumbCenter,
                    style = Stroke(width = (2.2f - 1.3f * burst).dp.toPx()),
                )
                // 参考 Codex Burst：16 粒子一次性环形扩散，680ms 后彻底消失。
                for (i in 0 until 16) {
                    val angle = 2.0 * PI * (i.toFloat() / 16f) + (codexParticleNoise(i, 31) - 0.5f) * 0.24f
                    val distance = (12f + 30f * codexParticleNoise(i, 32)).dp.toPx() * easedBurst
                    val particleCenter = Offset(
                        thumbX + cos(angle).toFloat() * distance,
                        centerY + sin(angle).toFloat() * distance,
                    )
                    val particleColor = when (i % 4) {
                        0 -> TierAuroraBlue
                        1 -> TierMeteorPearl
                        else -> colors.recommend
                    }
                    drawCircle(
                        color = particleColor.copy(
                            alpha = (1f - burst) * (0.55f + 0.45f * codexParticleNoise(i, 33)) * ultraAmount,
                        ),
                        radius = (1.2f + 1.5f * codexParticleNoise(i, 34)).dp.toPx() * (1f - 0.35f * burst),
                        center = particleCenter,
                    )
                }
            }
            drawCircle(color = colors.surface, radius = radius, center = thumbCenter)
            drawCircle(
                color = highlight,
                radius = radius,
                center = thumbCenter,
                style = Stroke(width = 1.8.dp.toPx()),
            )
            drawCircle(color = highlight, radius = 2.2.dp.toPx(), center = thumbCenter)
            if (ultraAmount > 0.01f) {
                val orbitRadius = radius + 5.dp.toPx()
                val orbitTopLeft = Offset(thumbX - orbitRadius, centerY - orbitRadius)
                val orbitSize = Size(orbitRadius * 2f, orbitRadius * 2f)
                val orbitAngle = (if (reduceMotion) 0.35f else flowPhase) * 360f
                drawArc(
                    color = TierMeteorPearl.copy(alpha = 0.72f * ultraAmount),
                    startAngle = orbitAngle,
                    sweepAngle = 84f,
                    useCenter = false,
                    topLeft = orbitTopLeft,
                    size = orbitSize,
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = TierAuroraBlue.copy(alpha = 0.46f * ultraAmount),
                    startAngle = orbitAngle + 180f,
                    sweepAngle = 56f,
                    useCenter = false,
                    topLeft = orbitTopLeft,
                    size = orbitSize,
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round),
                )
                val dotAngle = orbitAngle * PI / 180.0
                drawCircle(
                    color = TierMeteorPearl.copy(alpha = 0.92f * ultraAmount),
                    radius = 1.9.dp.toPx(),
                    center = Offset(
                        thumbX + cos(dotAngle).toFloat() * orbitRadius,
                        centerY + sin(dotAngle).toFloat() * orbitRadius,
                    ),
                )
            }
        }
    }
}

/**
 * 首页紧凑档位条：默认只展示当前档位 + 可直接拖动的五档横向滑杆；
 * 预算、引擎与语言模型细节收进「详情」弹层，不在首页堆字。
 */
@Composable
fun CodexTierBar(
    tier: AnalysisTier,
    onTierChange: (AnalysisTier) -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = PaperTheme.colors
    val level = tier.codexIndex()
    val compactCopy = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
    PaperCard(
        modifier = modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (compactCopy) "档位" else "思考档位",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textSecondary,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = tier.codexLevelName(),
                style = PaperTheme.type.label.copy(
                    fontWeight = FontWeight.Bold,
                    color = if (level >= EffortNames.lastIndex) colors.recommend else colors.accent,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 34.dp)
                    .clip(PaperRadii.pill)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onOpenDetails,
                    )
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "预算详情",
                        style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                        color = colors.accent,
                        maxLines = 1,
                    )
                    PaperIcon(PaperIconKind.CHEVRON, Modifier.size(12.dp), tint = colors.accent)
                }
            }
        }
        CodexEffortControl(
            sliderHeight = 34.dp,
            effortLevel = level,
            onEffortChange = { index -> onTierChange(codexIndexToTier(index)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            showTickLabels = false,
        )
    }
}

/** 首页右上角档位按钮展开的悬浮选择窗口：线性展开、五档刻度 + 滑杆 + 真实预算明细。 */
@Composable
fun TierPopupWindow(
    tier: AnalysisTier,
    onTierChange: (AnalysisTier) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val level = tier.codexIndex()
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .widthIn(min = 272.dp, max = 320.dp)
            .testTag("tier_popup")
            .liquidGlass(
                radius = 24.dp,
                containerColor = liquidDeepContainerColor(),
                blurRadius = 9.dp,
                refractionHeight = 14.dp,
                refractionAmount = 20.dp,
                shadowRadius = 22.dp,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "思考档位",
                    style = PaperTheme.type.caption.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp,
                    ),
                    color = colors.textSecondary,
                )
                val compactHint = if (tier == AnalysisTier.ULTRA_MAX) {
                    "约 60–120 秒起"
                } else {
                    tier.targetHint
                }
                val tierTitle = "${tier.codexLevelName()} · $compactHint"
                val titleColor = if (level >= EffortNames.lastIndex) colors.recommend else colors.accent
                Row(
                    modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(tierTitle) },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = tier.codexLevelName(),
                        style = PaperTheme.type.title.copy(
                            fontSize = if (tier == AnalysisTier.ULTRA_MAX) 20.sp else 22.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                        ),
                        color = titleColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = "  ·  $compactHint",
                        style = PaperTheme.type.label.copy(
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = titleColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onDismiss,
                    )
                    .semantics { contentDescription = "关闭档位窗口" },
                contentAlignment = Alignment.Center,
            ) {
                PaperIcon(PaperIconKind.CLOSE, Modifier.size(18.dp), tint = colors.textSecondary)
            }
        }
        Spacer(Modifier.height(6.dp))
        CodexEffortControl(
            sliderHeight = 68.dp,
            effortLevel = level,
            onEffortChange = { index -> onTierChange(codexIndexToTier(index)) },
            modifier = Modifier.fillMaxWidth(),
            showTickLabels = true,
        )
    }
}

/** 档位详情弹层内容：滑杆 + 真实预算清单，不嵌套第二层弹窗。 */
@Composable
fun TierBudgetDetailContent(
    tier: AnalysisTier,
    onTierChange: (AnalysisTier) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = PaperTheme.colors
    val level = tier.codexIndex()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "${tier.codexLevelName()} · ${tier.targetHint}",
            style = PaperTheme.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp),
            color = if (level >= EffortNames.lastIndex) colors.recommend else colors.accent,
        )
        CodexEffortControl(
            sliderHeight = 60.dp,
            effortLevel = level,
            onEffortChange = { index -> onTierChange(codexIndexToTier(index)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            showTickLabels = true,
        )
        Text(
            text = "时限是引擎搜索预算，找到必胜/必防会提前返回；复核引擎仅在兼容尺寸、已开启且资源允许时运行。",
            style = PaperTheme.type.caption.copy(fontSize = 11.sp, lineHeight = 15.sp),
            color = colors.textTertiary,
        )
    }
}
