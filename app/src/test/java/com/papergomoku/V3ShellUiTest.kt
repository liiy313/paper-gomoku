package com.papergomoku

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.ui.AnalysisActivity
import com.papergomoku.ui.CoachActivity
import com.papergomoku.ui.ManagerActivity
import com.papergomoku.ui.ReviewActivity
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.glass.GlassTier
import com.papergomoku.v3.glass.glassTierFor
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.PaperThemeMode
import com.papergomoku.v3.theme.PaperUiPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3ShellUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private fun waitText(text: String, timeoutMs: Long = 4_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitNoText(text: String, timeoutMs: Long = 4_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun dismissInitialSideSheetIfOpen() {
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    @Test
    fun glassTierMatrixMatchesDesignFallbackContract() {
        assertEquals(GlassTier.SOLID_FALLBACK, glassTierFor(26, GlassMode.FULL))
        assertEquals(GlassTier.SOLID_FALLBACK, glassTierFor(30, GlassMode.FULL))
        assertEquals(GlassTier.BLUR_APPROX, glassTierFor(31, GlassMode.FULL))
        assertEquals(GlassTier.BLUR_APPROX, glassTierFor(32, GlassMode.FULL))
        assertEquals(GlassTier.FULL_REFRACTION, glassTierFor(33, GlassMode.FULL))
        assertEquals(GlassTier.FULL_REFRACTION, glassTierFor(37, GlassMode.FULL))
        assertEquals(GlassTier.FULL_REFRACTION, glassTierFor(35, GlassMode.BALANCED))
        assertEquals(GlassTier.SOLID_FALLBACK, glassTierFor(37, GlassMode.OFF))
    }

    @Test
    fun fourRootTabsSwitchAndPreserveModelsSegmentState() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        assertTrue(compose.onAllNodesWithText("对局").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("分析").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("模型").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("设置").fetchSemanticsNodes().isNotEmpty())

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        assertTrue(compose.onAllNodesWithText("局面分析").fetchSemanticsNodes().isNotEmpty())

        compose.onNodeWithText("模型").performClick()
        waitText("语言模型")
        compose.onNodeWithText("棋力引擎").performClick()
        waitText("Rapfi")

        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")

        // 回到「模型」应恢复「棋力引擎」分段状态（saveState / restoreState）
        compose.onNodeWithText("模型").performClick()
        waitText("Rapfi")
        assertTrue(compose.onAllNodesWithText("PentaZen").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun bottomSheetMenuAndLegacyEntryIntentsWork() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()

        compose.onNodeWithText("棋盘 15×15").performClick()
        waitText("棋盘尺寸")
        assertTrue(compose.onAllNodesWithText("5–40 任意矩形").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithContentDescription("关闭").performClick()
        waitNoText("棋盘尺寸")

        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithContentDescription("更多菜单").performClick()
        waitText("隐私与许可")

        // 打开隐私许可弹层（菜单点击后先收起菜单，再展示 GlassTinted 弹层）
        compose.onNodeWithText("隐私与许可").performClick()
        compose.waitUntil(4_000) {
            compose.onAllNodesWithText("不登录、无广告", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("关闭").performClick()
        waitNoText("隐私与许可")
    }

    private fun assertSettingsEntryLaunches(label: String, target: Class<*>) {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithText("现有 V2 功能入口").performSemanticsAction(SemanticsActions.OnClick)
        waitText(label)
        // 「更多菜单」浮层覆盖在设置页顶部，这里验证 V2 入口 onClick 接线本身，直接走语义点击避免被浮层命中测试遮挡。
        compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertNotNull("点击「$label」应启动 V2 页面", intent)
        assertEquals(target.name, intent.component?.className)
    }

    @Test
    fun legacyMatchEntryLaunchesMainActivity() {
        assertSettingsEntryLaunches("完整对局 · 全自动代脑", MainActivity::class.java)
    }

    @Test
    fun legacyAnalysisEntryLaunchesAnalysisActivity() {
        assertSettingsEntryLaunches("专业分析工作台", AnalysisActivity::class.java)
    }

    @Test
    fun legacyCoachEntryLaunchesCoachActivity() {
        assertSettingsEntryLaunches("AI 教练", CoachActivity::class.java)
    }

    @Test
    fun legacyReviewEntryLaunchesReviewActivity() {
        assertSettingsEntryLaunches("整盘复盘", ReviewActivity::class.java)
    }

    @Test
    fun legacyManagerEntryLaunchesManagerActivity() {
        assertSettingsEntryLaunches("引擎与模型管理", ManagerActivity::class.java)
    }

    @Test
    fun appearanceSettingsPersistToV3Preferences() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithText("外观与显示").performClick()
        waitText("深色")

        val prefs = PaperUiPreferences(compose.activity)
        compose.onNodeWithText("深色").performClick()
        compose.waitForIdle()
        assertEquals(PaperThemeMode.DARK, prefs.load().themeMode)

        compose.onNodeWithText("关闭").performClick()
        compose.waitForIdle()
        assertEquals(GlassMode.OFF, prefs.load().glassMode)
        assertTrue(compose.onAllNodesWithText("已关闭玻璃", substring = true).fetchSemanticsNodes().isNotEmpty())

        compose.onNodeWithText("精简").performClick()
        compose.waitForIdle()
        assertEquals(com.papergomoku.v3.theme.MotionMode.REDUCED, prefs.load().motionMode)
    }
}