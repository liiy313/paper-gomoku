package com.papergomoku

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.catalog.utils.DampedDragAnimation
import com.papergomoku.v3.liquid.LiquidIndicatorPositionKey
import com.papergomoku.v3.liquid.LiquidSegmentedControl
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.MotionMode
import com.papergomoku.v3.theme.PaperGomokuTheme
import com.papergomoku.v3.theme.PaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * 全站液态分段控件（PaperSegmentedControl 统一委托的 LiquidSegmentedControl）与液态底层按压状态机回归。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-560dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class V3LiquidSegmentedControlTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun indicatorPos(): Float {
        val nodes = compose.onAllNodesWithTag("liquid_segmented_indicator").fetchSemanticsNodes()
        check(nodes.size == 1) { "应有且仅有一颗移动胶囊，实际 ${nodes.size}" }
        return nodes.first().config[LiquidIndicatorPositionKey]
    }

    private fun advanceFrames(n: Int) {
        repeat(n) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tappingTabsSlidesSingleCapsuleContinuouslyAndNeverDuplicatesCallbacks() {
        val calls = mutableListOf<Int>()
        compose.setContent {
            var selected by remember { mutableIntStateOf(0) }
            PaperGomokuTheme(glassMode = GlassMode.OFF, motionMode = MotionMode.FULL) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    LiquidSegmentedControl(
                        options = listOf("局面分析", "棋局复盘", "AI 教练"),
                        selectedIndex = selected,
                        onSelect = {
                            calls.add(it)
                            selected = it
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0f, indicatorPos(), 0.001f)

        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithText("棋局复盘").performClick()
            val samples1 = mutableListOf<Float>()
            repeat(6) {
                advanceFrames(1)
                samples1.add(indicatorPos())
            }
            println("SEG_SAMPLES_0_TO_1=$samples1")
            val firstMoving1 = samples1.first { it > 0.005f }
            assertTrue("胶囊应连续起步而非瞬移到终点，samples=$samples1", firstMoving1 < 0.85f)
            advanceFrames(90)
            assertEquals(1f, indicatorPos(), 0.01f)
            assertEquals(listOf(1), calls)

            // 从 1 切到 2
            compose.onNodeWithText("AI 教练").performClick()
            val samples2 = mutableListOf<Float>()
            repeat(6) {
                advanceFrames(1)
                samples2.add(indicatorPos())
            }
            println("SEG_SAMPLES_1_TO_2=$samples2")
            val firstMoving2 = samples2.first { it > 1.005f }
            assertTrue("第二次切换也应从当前位置连续起步，samples=$samples2", firstMoving2 < 1.85f)
            advanceFrames(90)
            assertEquals(2f, indicatorPos(), 0.01f)
            assertEquals(listOf(1, 2), calls)

            // 重复点击已选中项不重复触发回调
            compose.onNodeWithText("AI 教练").performClick()
            advanceFrames(30)
            assertEquals("重复点击当前项不应再回调 onSelect", listOf(1, 2), calls)
            assertEquals(2f, indicatorPos(), 0.01f)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }

    @Test
    fun rapidReversalSettlesOnLatestTabWithoutJumpBack() {
        val calls = mutableListOf<Int>()
        compose.setContent {
            var selected by remember { mutableIntStateOf(0) }
            PaperGomokuTheme(glassMode = GlassMode.OFF, motionMode = MotionMode.FULL) {
                LiquidSegmentedControl(
                    options = listOf("局面分析", "棋局复盘", "AI 教练"),
                    selectedIndex = selected,
                    onSelect = {
                        calls.add(it)
                        selected = it
                    },
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        compose.waitForIdle()
        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithText("AI 教练").performClick()
            var guard = 0
            while (indicatorPos() < 0.35f && guard < 30) {
                advanceFrames(1)
                guard++
            }
            val midToThird = indicatorPos()
            compose.onNodeWithText("局面分析").performClick()
            // 点击当下旧动画必须已被 MutatorMutex 取消、目标值切回 0
            var minAfter = midToThird
            repeat(8) {
                advanceFrames(1)
                minAfter = minOf(minAfter, indicatorPos())
            }
            println("SEG_REVERSAL mid=$midToThird minAfter=$minAfter")
            assertTrue("反向切换后应向原选中项回落而非继续冲向 2，mid=$midToThird minAfter=$minAfter", minAfter < midToThird - 0.02f && minAfter > -0.2f)
            compose.onNodeWithText("棋局复盘").performClick()
            advanceFrames(120)
            assertEquals(1f, indicatorPos(), 0.01f)
            assertEquals(listOf(2, 0, 1), calls)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }

    @Test
    fun rejectedSelectionNeverDriftsAndExternalConfirmationStillSlidesCapsule() {
        val requested = mutableListOf<Int>()
        val externalSelected = androidx.compose.runtime.mutableIntStateOf(0)
        compose.setContent {
            val selected = externalSelected.intValue
            PaperGomokuTheme(glassMode = GlassMode.OFF, motionMode = MotionMode.FULL) {
                LiquidSegmentedControl(
                    options = listOf("全自动代脑", "专业分析"),
                    selectedIndex = selected, // 外部控制（如弹确认框，确认后才改 selectedIndex）
                    onSelect = { requested.add(it) },
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        compose.waitForIdle()
        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithText("专业分析").performClick()
            // 外层尚未采纳（确认框未点确定）：回调已送达一次，但胶囊不能漂移到未确认项
            advanceFrames(60)
            assertEquals(listOf(1), requested)
            assertEquals("外层未确认时胶囊必须停在真实选中项上", 0f, indicatorPos(), 0.001f)

            // 外层确认后改变 selectedIndex：胶囊必须从 0 平滑连续滑到 1
            compose.runOnIdle { externalSelected.intValue = 1 }
            val samples = mutableListOf<Float>()
            repeat(8) {
                advanceFrames(1)
                samples.add(indicatorPos())
            }
            advanceFrames(90)
            println("SEG_EXTERNAL_ACCEPT_SAMPLES=$samples")
            assertTrue("外部确认切换后应平滑移动而非瞬移", samples[1] < 0.85f && samples.last() > samples[1])
            assertEquals(1f, indicatorPos(), 0.01f)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }

    @Test
    fun horizontalDragCommitsOnceAndVerticalDragYieldsToPageScroll() {
        val calls = mutableListOf<Int>()
        var scrollRef: ScrollState? = null
        compose.setContent {
            var selected by remember { mutableIntStateOf(0) }
            val scrollState = rememberScrollState(initial = 120)
            scrollRef = scrollState
            PaperGomokuTheme(glassMode = GlassMode.OFF, motionMode = MotionMode.FULL) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(16.dp),
                ) {
                    Spacer(Modifier.height(200.dp))
                    LiquidSegmentedControl(
                        options = listOf("局面分析", "棋局复盘", "AI 教练"),
                        selectedIndex = selected,
                        onSelect = {
                            calls.add(it)
                            selected = it
                        },
                        modifier = Modifier.testTag("drag_segmented"),
                    )
                    Spacer(Modifier.height(1200.dp))
                }
            }
        }
        compose.waitForIdle()

        // 横向从第 0 项拖到第 2 项松手：应只提交一次 index=2
        compose.onNodeWithTag("drag_segmented").performTouchInput {
            val y = centerY
            val slotW = (width.toFloat()) / 3f
            down(Offset(slotW * 0.5f, y))
            var x = slotW * 0.5f
            val targetX = slotW * 2.5f
            repeat(12) {
                x += (targetX - (slotW * 0.5f)) / 12f
                moveTo(Offset(x, y), delayMillis = 16)
            }
            up()
        }
        compose.waitUntil(3_000) { indicatorPos() > 1.99f }
        compose.waitForIdle()
        assertEquals(listOf(2), calls)

        // 纵向拖动：不应误触分段切换，且外层页面必须能正常竖向滚动（未被分段控件吞事件）
        val beforeScroll = scrollRef!!.value
        compose.onNodeWithTag("drag_segmented").performTouchInput {
            down(center)
            repeat(14) {
                moveBy(Offset(0f, -16f), delayMillis = 16)
            }
            up()
        }
        compose.waitUntil(2_000) { scrollRef!!.value != beforeScroll }
        compose.waitForIdle()
        assertEquals("纵向滑动不应触发分段切换回调", listOf(2), calls)
        assertTrue("纵向滑动应交给外层页面滚动", scrollRef!!.value > beforeScroll)
        assertEquals(2f, indicatorPos(), 0.02f)
    }

    @Test
    fun dampedDragPressReleaseRapidSequenceNeverLeavesStuckPressProgress() {
        var animRef: DampedDragAnimation? = null
        compose.setContent {
            val scope = rememberCoroutineScope()
            animRef = remember {
                DampedDragAnimation(
                    animationScope = scope,
                    initialValue = 0f,
                    valueRange = 0f..3f,
                    visibilityThreshold = 0.001f,
                    initialScale = 1f,
                    pressedScale = 1.4f,
                    onDragStarted = {},
                    onDragStopped = {},
                    onDrag = { _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        try {
            compose.mainClock.autoAdvance = false
            val anim = animRef!!
            // 模拟连点/抢按：press-release-press-animateToValue-release-press-release
            anim.press()
            advanceFrames(3)
            anim.release()
            anim.press()
            advanceFrames(2)
            anim.animateToValue(2f)
            anim.release()
            anim.press()
            advanceFrames(1)
            anim.release()
            anim.press() // 最后一次按下后松开
            advanceFrames(4)
            assertTrue("按压进度应跟随按下上升", anim.pressProgress > 0.05f)
            anim.release()

            // 给足超时上限之外的帧数（> 800ms），按压与缩放必须完全归零且不卡死
            advanceFrames(90)
            assertEquals("pressProgress 不得卡在按压态", 0f, anim.pressProgress, 0.01f)
            assertEquals("scaleX 必须回到 initialScale", 1f, anim.scaleX, 0.01f)
            assertEquals("scaleY 必须回到 initialScale", 1f, anim.scaleY, 0.01f)

            // 再测 updateValue 与 animateToValue 混用后 release 也能按时收尾
            anim.updateValue(1.5f)
            assertEquals("连续拖动必须同步更新松手目标", 1.5f, anim.targetValue, 0.001f)
            advanceFrames(2)
            anim.animateToValue(3f)
            anim.release()
            advanceFrames(90)
            assertEquals(0f, anim.pressProgress, 0.01f)
            assertTrue(abs(anim.value - 3f) < 0.05f)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }
}
