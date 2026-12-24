package com.papergomoku

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.papergomoku.settings.ProSettings
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.MotionMode
import com.papergomoku.v3.theme.PaperThemeMode
import com.papergomoku.v3.theme.PaperUiPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * M5 设置页截图：全部由 Robolectric 真实渲染当前 Compose 页面与真实设置状态，
 * 不是设计稿、不是真机截图。来源说明由 m5-evidence/screenshots/README.md 同步标注。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3SettingsScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private val shotsDir: File
        get() {
            val configured = System.getenv("M5_SCREENSHOT_EVIDENCE")?.takeIf { it.isNotBlank() }
            return (configured?.let { File(it) } ?: File(System.getProperty("user.dir"), "build/screenshots-m5"))
                .apply { mkdirs() }
        }

    // ------------------------------------------------------------ helpers

    private fun waitText(text: String, timeoutMs: Long = 8_000) {
        compose.waitUntil(timeoutMs) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitDesc(desc: String, timeoutMs: Long = 8_000) {
        compose.waitUntil(timeoutMs) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File(shotsDir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("M5_SCREENSHOT=" + out.absolutePath)
        bmp.recycle()
    }

    private fun dismissInitialSideSheetIfOpen() {
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun clickText(text: String, scroll: Boolean = true, desc: Boolean = false) {
        compose.waitForIdle()
        val node = if (desc) compose.onNodeWithContentDescription(text) else compose.onNodeWithText(text)
        if (scroll) runCatching { node.performScrollTo() }
        node.performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun scrollDown() {
        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, bottom * 0.72f),
                end = Offset(centerX, top + height * 0.20f),
                durationMillis = 320L,
            )
        }
        compose.waitForIdle()
    }

    private fun scrollBottom() {
        scrollDown()
        scrollDown()
    }

    private fun scrollTop() {
        scrollUp()
        scrollUp()
    }

    private fun scrollUp() {
        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, top + height * 0.28f),
                end = Offset(centerX, bottom * 0.80f),
                durationMillis = 320L,
            )
        }
        compose.waitForIdle()
    }

    private fun openSettings() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
    }

    private fun openSection(title: String) {
        clickText(title)
        waitDesc("返回")
    }

    private fun backToHome() {
        clickText("返回", scroll = false, desc = true)
        waitText("现有 V2 功能入口")
        waitDesc("更多菜单")
    }

    // ------------------------------------------------------------ tests

    @Test
    fun captureAllSettingsPagesLightAndDark() {
        val prefs = PaperUiPreferences(compose.activity)
        prefs.saveTheme(PaperThemeMode.LIGHT)
        prefs.saveGlass(GlassMode.FULL)
        prefs.saveMotion(MotionMode.SYSTEM)

        openSettings()
        capture("m5-light-home-top.png")
        scrollBottom()
        capture("m5-light-home-bottom.png")
        scrollTop()

        openSection("外观与显示")
        capture("m5-light-appearance.png")
        backToHome()

        openSection("对局与规则")
        capture("m5-light-game-top.png")
        scrollBottom()
        capture("m5-light-game-bottom.png")
        scrollTop()
        backToHome()

        openSection("AI 与分析")
        capture("m5-light-ai-top.png")
        scrollBottom()
        capture("m5-light-ai-bottom.png")
        scrollTop()
        backToHome()

        openSection("性能与资源")
        capture("m5-light-resources-top.png")
        scrollBottom()
        capture("m5-light-resources-bottom.png")
        scrollTop()
        backToHome()

        openSection("数据与隐私")
        capture("m5-light-data-top.png")
        scrollBottom()
        capture("m5-light-data-bottom.png")
        scrollTop()
        backToHome()

        openSection("关于与版本")
        capture("m5-light-about-top.png")
        scrollBottom()
        capture("m5-light-about-bottom.png")
        scrollTop()
        clickText("开源许可与第三方组件")
        waitText("来自 APK assets/licenses 的真实声明")
        capture("m5-light-licenses-top.png")
        scrollBottom()
        capture("m5-light-licenses-bottom.png")
        scrollTop()
        clickText("返回", scroll = false, desc = true)
        waitText("关于与版本")
        backToHome()

        openSection("现有 V2 功能入口")
        waitText("完整对局 · 全自动代脑")
        capture("m5-light-legacy.png")
        backToHome()

        // ---- 深色主题（真实保存到 PaperUiPreferences 后重建 Activity 恢复）
        prefs.saveTheme(PaperThemeMode.DARK)
        compose.activityRule.scenario.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        // 重建后可能停留在设置子页：通过底部导航切到对局再进设置，验证会话/主题保留并回到设置首页。
        compose.waitUntil(8_000) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodesWithText("对局").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        waitDesc("更多菜单")
        capture("m5-dark-home-top.png")
        scrollBottom()
        capture("m5-dark-home-bottom.png")
        scrollTop()

        openSection("外观与显示")
        capture("m5-dark-appearance.png")
        backToHome()

        openSection("对局与规则")
        capture("m5-dark-game-top.png")
        scrollBottom()
        capture("m5-dark-game-bottom.png")
        scrollTop()
        backToHome()

        openSection("AI 与分析")
        capture("m5-dark-ai-top.png")
        scrollBottom()
        capture("m5-dark-ai-bottom.png")
        scrollTop()
        backToHome()

        openSection("性能与资源")
        capture("m5-dark-resources-top.png")
        scrollBottom()
        capture("m5-dark-resources-bottom.png")
        scrollTop()
        backToHome()

        openSection("数据与隐私")
        capture("m5-dark-data-top.png")
        scrollBottom()
        capture("m5-dark-data-bottom.png")
        scrollTop()
        backToHome()

        openSection("关于与版本")
        capture("m5-dark-about-top.png")
        scrollBottom()
        capture("m5-dark-about-bottom.png")
        scrollTop()
        clickText("开源许可与第三方组件")
        waitText("来自 APK assets/licenses 的真实声明")
        capture("m5-dark-licenses-top.png")
        clickText("返回", scroll = false, desc = true)
        waitText("关于与版本")
        backToHome()

        openSection("现有 V2 功能入口")
        waitText("完整对局 · 全自动代脑")
        capture("m5-dark-legacy.png")
        backToHome()
    }

    @Test
    fun captureBoardSizeManualSwitchesAndClearConfirmationSheets() {
        val prefs = PaperUiPreferences(compose.activity)
        prefs.saveTheme(PaperThemeMode.LIGHT)
        prefs.saveGlass(GlassMode.FULL)
        prefs.saveMotion(MotionMode.SYSTEM)

        // 真实专业模式棋局 2 手，用于确认弹层展示真实手数。
        val mc = compose.activity.matchControllerForTest
        compose.runOnUiThread {
            mc.switchToProMode()
            mc.onBoardTapped(7, 7)
            mc.onBoardTapped(8, 8)
            compose.activity.settingsControllerForTest.refresh()
        }
        compose.waitForIdle()

        openSettings()
        openSection("对局与规则")
        clickText("修改尺寸")
        waitText("12×18 矩形")
        capture("m5-light-board-size-sheet.png")
        clickText("关闭", scroll = false, desc = true)
        waitDesc("返回")
        backToHome()

        openSection("性能与资源")
        clickText("手动模式")
        waitText("手动模式：可单独启停；Rapfi 主力固定启用")
        scrollDown()
        clickText("开关 PentaZen", scroll = false, desc = true)
        capture("m5-light-resources-manual.png")
        scrollUp()
        backToHome()

        openSection("数据与隐私")
        clickText("清除棋局存档")
        waitText("清除当前棋局")
        waitText("确认清除棋局")
        capture("m5-light-confirm-clear-game.png")
        clickText("取消", scroll = false)
        waitText("清除棋局存档")
        backToHome()
    }
}