package com.papergomoku

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.papergomoku.v3.ShellActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * 首页布局修复的真实逻辑尺寸回归：
 * 一加 15 为 1080×2354 / density 560（3.5x），即 308×672dp；Robolectric 渲染不注入系统栏 inset，
 * 因此额外用 308×620dp 与 1.5 倍系统字体模拟被状态栏/手势区占用后的保守视口。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w308dp-h672dp-560dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3HomeLayoutTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private val shotsDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }

    private fun waitText(text: String, timeoutMs: Long = 5_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitContains(text: String, timeoutMs: Long = 5_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitNoText(text: String, timeoutMs: Long = 5_000) {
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

    private fun pressBack() {
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File(shotsDir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("V3_HOME_SCREENSHOT=" + out.absolutePath)
        bmp.recycle()
    }

    private fun density(): Float = compose.activity.resources.displayMetrics.density

    private fun pxToDp(px: Float): Float = px / density()

    private fun boardBounds() = compose
        .onAllNodesWithContentDescription("五子棋棋盘", substring = true)
        .fetchSemanticsNodes()
        .first()
        .boundsInRoot

    private fun bottomBarBounds() = compose
        .onNodeWithTag("glass_bottom_bar")
        .fetchSemanticsNode()
        .boundsInRoot

    private fun zoomRowBounds() = compose
        .onNodeWithContentDescription("适应棋盘")
        .fetchSemanticsNode()
        .boundsInRoot

    private fun rootBounds() = compose.onRoot().fetchSemanticsNode().boundsInRoot

    private fun assertHomeGeometry(
        label: String,
        minBoardDp: Float = 250f,
        maxBoardTopDp: Float = 260f,
    ) {
        val root = rootBounds()
        val board = boardBounds()
        val zoom = zoomRowBounds()
        val bar = bottomBarBounds()
        val boardTopDp = pxToDp(board.top)
        val boardWidthDp = pxToDp(board.width)
        val boardHeightDp = pxToDp(board.height)
        val barHeightDp = pxToDp(bar.height)
        val boardToBarGapDp = pxToDp(bar.top - board.bottom)
        val zoomToBarGapDp = pxToDp(bar.top - zoom.bottom)
        val geometryLine = (
            "V3_LAYOUT[$label] viewport=%.1fx%.1fdp boardTop=%.1fdp board=%.1fx%.1fdp " +
                "barTop=%.1fdp barHeight=%.1fdp boardGap=%.1fdp zoomGap=%.1fdp"
            ).format(
                pxToDp(root.width), pxToDp(root.height), boardTopDp,
                boardWidthDp, boardHeightDp, pxToDp(bar.top), barHeightDp,
                boardToBarGapDp, zoomToBarGapDp,
            )
        println(geometryLine)
        assertTrue(
            "$label 棋盘底部不能落入底栏：board.bottom=${board.bottom} bar.top=${bar.top}",
            board.bottom <= bar.top - 1f,
        )
        assertTrue(
            "$label 缩放控制行不能被底栏遮挡：zoom.bottom=${zoom.bottom} bar.top=${bar.top}",
            zoom.bottom <= bar.top - 1f,
        )
        assertTrue("$label 棋盘应占据首页主动视区：top=${boardTopDp}dp", boardTopDp < maxBoardTopDp)
        assertTrue("$label 棋盘宽度应保持主视觉尺寸：width=${boardWidthDp}dp", boardWidthDp >= minBoardDp)
        assertTrue("$label 棋盘应保持接近方形：h=${boardHeightDp}dp", boardHeightDp >= boardWidthDp * 0.92f)
        assertTrue("$label 底栏高度应已压缩到约 58dp：$barHeightDp", abs(barHeightDp - 58f) <= 2f)
        assertTrue("$label 底栏必须留在视口内", bar.bottom <= root.bottom + 1f && bar.top >= 0f)
    }

    @Test
    fun homeLayoutKeepsEntireBoardAboveBottomBarAtDeviceViewport() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitText("展开")
        compose.waitForIdle()
        capture("home-layout-308x672-after.png")
        assertHomeGeometry("308x672")
    }

    @Test
    fun tierSheetExpandsCollapsesAndKeepsSharedTier() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitText("展开")
        compose.waitUntil(2_000) {
            compose.onAllNodesWithText("当前思考档位", substring = true).fetchSemanticsNodes().isEmpty()
        }

        compose.onNodeWithText("展开").performClick()
        waitText("分析档位")
        waitContains("当前思考档位：")
        capture("home-layout-308x672-tier-expanded.png")

        compose.onNodeWithContentDescription("思考档位 高").performClick()
        waitText("当前思考档位：高 · High")

        pressBack()
        waitNoText("分析档位")
        waitText("当前 · 高 · High")
        capture("home-layout-308x672-tier-collapsed.png")
        assertHomeGeometry("档位收起后")

        compose.onNodeWithText("展开").performClick()
        waitText("分析档位")
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
        waitNoText("分析档位")
        waitText("展开")
        compose.waitForIdle()
        assertHomeGeometry("关闭按钮收起后")
    }

    private fun bottomTabCenter(label: String): Offset {
        val nodes = compose.onAllNodesWithText(label).fetchSemanticsNodes()
        val node = nodes.maxByOrNull { it.boundsInRoot.top }
            ?: error("找不到底栏标签：$label")
        return node.boundsInRoot.center
    }

    private fun swipeBottomBar(fromLabel: String, toLabel: String) {
        val root = rootBounds()
        val start = bottomTabCenter(fromLabel) - root.topLeft
        val end = bottomTabCenter(toLabel) - root.topLeft
        compose.onRoot().performTouchInput {
            swipe(start, end, durationMillis = 550)
        }
        compose.waitForIdle()
    }

    @Test
    fun bottomBarTapAndHorizontalSwipeWork() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        compose.onNodeWithText("模型").performClick()
        waitText("语言模型")
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")

        // 右滑：分析 -> 模型
        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        swipeBottomBar("分析", "模型")
        waitText("语言模型")

        // 左滑：模型 -> 对局（跨两个 tab）
        swipeBottomBar("模型", "对局")
        waitText("纸上五子棋")
        assertHomeGeometry("左右滑动返回首页")
    }

    @Test
    fun predictiveBackEntryPointsStillDismissOrReturn() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()

        compose.onNodeWithText("展开").performClick()
        waitText("分析档位")
        pressBack()
        waitNoText("分析档位")

        compose.onNodeWithContentDescription("对局菜单").performClick()
        waitText("AI 教练")
        pressBack()
        waitNoText("AI 教练")

        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
        compose.onNodeWithText("外观与显示").performClick()
        waitText("深色")
        pressBack()
        waitText("现有 V2 功能入口")

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        pressBack()
        waitText("纸上五子棋")
        waitText("展开")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w308dp-h620dp-560dpi")
    fun compactHeightViewportKeepsBoardAboveBar() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitText("展开")
        compose.waitForIdle()
        capture("home-layout-308x620-after.png")
        assertHomeGeometry("308x620 保守视口")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w308dp-h620dp-560dpi", fontScale = 1.5f)
    fun largeSystemFontKeepsBoardVisibleOrScrollReachable() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitText("展开")
        compose.waitForIdle()
        capture("home-layout-308x620-font150-after.png")
        assertHomeGeometry("308x620 + 1.5x 字体", minBoardDp = 195f, maxBoardTopDp = 320f)
    }
}