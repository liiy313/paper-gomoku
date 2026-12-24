package com.papergomoku

import android.graphics.Bitmap
import android.graphics.Canvas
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.papergomoku.v3.ShellActivity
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
 * M1 视觉回归截图。全部由 Robolectric (SDK 35, NATIVE graphics, 360x800dp xxhdpi)
 * 真实渲染同一套 Compose 代码得到，不是设计稿、不是真机截图。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3ScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private val shotsDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }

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

    private fun capture(name: String, wait: Boolean = true) {
        if (wait) compose.waitForIdle()
        // 与 Compose 测试框架的渲染/绘制管线同步，Haze 的 GraphicsLayer 才能被正确合成。
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File(shotsDir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("V3_SCREENSHOT=" + out.absolutePath)
        bmp.recycle()
    }

    /** M2 首次启动会弹出执棋方选择弹层；M1 回归测试先关闭它以回到对局页。 */
    private fun dismissInitialSideSheetIfOpen() {
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    private fun pressBack() {
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    @Test
    fun captureLightAndDarkPages() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        capture("v3-light-match.png")

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        capture("v3-light-analysis.png")

        compose.onNodeWithText("模型").performClick()
        waitText("语言模型")
        capture("v3-light-models.png")

        compose.onNodeWithText("棋力引擎").performClick()
        waitText("Rapfi")
        capture("v3-light-models-engines.png")

        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        capture("v3-light-settings.png")

        compose.onNodeWithText("外观与显示").performClick()
        waitText("深色")
        compose.onNodeWithText("深色").performClick()
        compose.waitForIdle()
        capture("v3-dark-settings-appearance.png")
        compose.onNodeWithContentDescription("返回").performClick()
        waitText("现有 V2 功能入口")
        capture("v3-dark-settings.png")

        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        capture("v3-dark-match.png")

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        capture("v3-dark-analysis.png")
    }

    @Test
    fun captureGlassOverlaysAndFallback() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("选择执棋方").performClick()
        waitText("执棋方")
        capture("v3-glass-sheet-side.png")
        pressBack()
        waitNoText("执棋方")

        compose.onNodeWithText("棋盘 15×15").performClick()
        waitText("棋盘尺寸")
        capture("v3-glass-sheet-size.png")
        pressBack()
        waitNoText("棋盘尺寸")

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        capture("v3-light-analysis-top.png")
        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, bottom * 0.72f),
                end = Offset(centerX, top + height * 0.22f),
                durationMillis = 350L,
            )
        }
        compose.waitForIdle()
        capture("v3-glass-nav-over-content.png")

        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithContentDescription("更多菜单").performClick()
        waitText("隐私与许可")
        capture("v3-glass-menu.png")
        pressBack()
        waitNoText("隐私与许可")

        compose.onNodeWithText("外观与显示").performClick()
        waitText("关闭")
        compose.onNodeWithText("关闭").performClick()
        compose.waitForIdle()
        capture("v3-glass-off-fallback-settings.png")
        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        capture("v3-glass-off-fallback-match.png")
    }

    @Test
    fun captureFreshDarkPages() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        PaperUiPreferences(compose.activity).saveTheme(PaperThemeMode.DARK)
        compose.activityRule.scenario.recreate()
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        capture("v3-dark-fresh-match.png")

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        capture("v3-dark-fresh-analysis.png")

        compose.onNodeWithText("模型").performClick()
        waitText("语言模型")
        capture("v3-dark-fresh-models.png")

        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        capture("v3-dark-fresh-settings.png")
    }

    @Test
    fun captureTabTransitionFrames() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("分析").performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeByFrame()

        val times = listOf(0, 50, 100, 150, 200, 250, 300, 360, 420)
        var elapsed = 0
        times.forEachIndexed { index, t ->
            val delta = t - elapsed
            if (delta > 0) compose.mainClock.advanceTimeBy(delta.toLong())
            elapsed = t
            capture("transition/frame_%02d_%03dms.png".format(index, t), wait = false)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        waitText("棋局分析")
        capture("transition/frame_end_analysis.png")
    }
}