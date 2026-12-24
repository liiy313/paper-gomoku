package com.papergomoku

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.catalog.components.LiquidBottomCapsulePositionKey
import com.kyant.backdrop.catalog.components.LiquidBottomCapsulePressKey
import com.kyant.backdrop.catalog.components.LiquidBottomTab
import com.kyant.backdrop.catalog.components.LiquidBottomTabs
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.MotionMode
import com.papergomoku.v3.theme.PaperGomokuTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-560dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiquidBottomTabsRegressionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capsuleFloat(press: Boolean): Float {
        val config = compose.onNodeWithTag("liquid_bottom_capsule").fetchSemanticsNode().config
        return config[if (press) LiquidBottomCapsulePressKey else LiquidBottomCapsulePositionKey]
    }

    private fun frames(n: Int) {
        repeat(n) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun rapidTapReverseAndLongPressNeverStickOrDuplicateSelection() {
        val calls = mutableListOf<Int>()
        val selected = mutableIntStateOf(0)
        compose.setContent {
            PaperGomokuTheme(glassMode = GlassMode.FULL, motionMode = MotionMode.FULL) {
                val backdrop = rememberLayerBackdrop()
                Box(Modifier.fillMaxSize().background(Color(0xFFF3F0E8))) {
                    Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
                    LiquidBottomTabs(
                        selectedTabIndex = { selected.intValue },
                        onTabSelected = {
                            calls.add(it)
                            selected.intValue = it
                        },
                        backdrop = backdrop,
                        tabsCount = 3,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(60.dp).testTag("bottom_tabs"),
                    ) {
                        listOf("对局", "分析", "模型").forEach { label ->
                            LiquidBottomTab(onClick = {
                                val index = listOf("对局", "分析", "模型").indexOf(label)
                                if (selected.intValue != index) {
                                    calls.add(index)
                                    selected.intValue = index
                                }
                            }) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithText("模型").performClick()
            frames(4)
            compose.onNodeWithText("对局").performClick()
            frames(3)
            compose.onNodeWithText("分析").performClick()
            frames(100)
            assertEquals(listOf(2, 0, 1), calls)
            assertEquals(1f, capsuleFloat(false), 0.02f)
            assertEquals(0f, capsuleFloat(true), 0.01f)

            // 点选与父层 release 不得重复回调；结束后材质按压进度必须归零。
            compose.onNodeWithText("模型").performClick()
            frames(100)
            assertEquals(listOf(2, 0, 1, 2), calls)
            assertEquals(2f, capsuleFloat(false), 0.02f)
            assertEquals(0f, capsuleFloat(true), 0.01f)

            compose.onNodeWithTag("bottom_tabs").performTouchInput {
                down(Offset(width * 0.84f, centerY))
                advanceEventTime(500)
            }
            frames(8)
            assertEquals(2f, capsuleFloat(false), 0.02f)
            assertTrue("长按应持续保持液态材质，press=${capsuleFloat(true)}", capsuleFloat(true) > 0.35f)
            compose.onNodeWithTag("bottom_tabs").performTouchInput { up() }
            frames(100)
            assertEquals("长按已选中项不应重复切页", listOf(2, 0, 1, 2), calls)
            assertEquals(0f, capsuleFloat(true), 0.01f)

            // 真实手指轻点：不触发子项 semantics onClick，必须由父层提交一次。
            compose.onNodeWithTag("bottom_tabs").performTouchInput {
                down(Offset(width * 0.16f, centerY))
                up()
            }
            frames(100)
            assertEquals(listOf(2, 0, 1, 2, 0), calls)
            assertEquals(0f, capsuleFloat(false), 0.02f)

            // 首项拖到末项：拖动清除轻点目标，只提交最终位置 2。
            compose.onNodeWithTag("bottom_tabs").performTouchInput {
                down(Offset(width * 0.16f, centerY))
                repeat(12) { step ->
                    moveTo(Offset(width * (0.16f + 0.68f * (step + 1) / 12f), centerY), delayMillis = 16)
                }
                up()
            }
            frames(100)
            assertEquals(listOf(2, 0, 1, 2, 0, 2), calls)
            assertEquals(2f, capsuleFloat(false), 0.02f)
            assertEquals(0f, capsuleFloat(true), 0.01f)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }
}
