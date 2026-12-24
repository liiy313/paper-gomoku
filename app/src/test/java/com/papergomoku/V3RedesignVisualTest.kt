package com.papergomoku

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import kotlin.math.abs
import com.papergomoku.v3.ShellActivity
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
 * 消费级重设计验收：暖白/墨青主题、棋盘优先首页、预算详情、真实问棋入口。
 * 仅验证新契约，不依赖旧版 V2 文案。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w308dp-h672dp-560dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class V3RedesignVisualTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private val shotsDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }

    private fun waitText(text: String, timeoutMs: Long = 6_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTextContains(text: String, timeoutMs: Long = 6_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitNoText(text: String, timeoutMs: Long = 6_000) {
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
        println("REDESIGN_SCREENSHOT=" + out.absolutePath)
        bmp.recycle()
    }

    private fun dp(px: Float): Float = px / compose.activity.resources.displayMetrics.density

    private fun liquidIndicatorPos(): Float? {
        val nodes = compose.onAllNodesWithTag("liquid_segmented_indicator").fetchSemanticsNodes()
        if (nodes.isEmpty()) return null
        return runCatching { nodes.first().config[com.papergomoku.v3.liquid.LiquidIndicatorPositionKey] }.getOrNull()
    }

    private fun waitTag(tag: String, timeoutMs: Long = 6_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitNoTag(tag: String, timeoutMs: Long = 6_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun captureAllRedesignedPages() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitTag("home_ai_bar")
        waitTag("home_tier_button")
        waitTag("home_mode_segmented")
        waitTag("home_undo_button")
        waitTag("home_new_game_button")
        assert(compose.onAllNodesWithContentDescription("对局菜单").fetchSemanticsNodes().isEmpty()) {
            "首页不应保留重复功能的三点菜单"
        }
        // 旧版入口不得出现在首页；独立「强度」按钮已删除，只保留右上角统一思考档位入口。
        assert(compose.onAllNodesWithText("V2", substring = true).fetchSemanticsNodes().isEmpty()) {
            "首页不应再出现旧版 V2 入口或文案"
        }
        assert(compose.onAllNodesWithText("强度", substring = true).fetchSemanticsNodes().isEmpty()) {
            "首页不应再出现独立的「强度·xx」按钮"
        }
        assert(compose.onAllNodesWithText("悔棋", substring = true).fetchSemanticsNodes().isEmpty()) {
            "首页悔棋/新开一局按钮应改为纯图标，不显示文字"
        }
        assert(compose.onAllNodesWithText("新开一局", substring = true).fetchSemanticsNodes().isEmpty()) {
            "首页悔棋/新开一局按钮应改为纯图标，不显示文字"
        }
        val board = compose.onAllNodesWithContentDescription("五子棋棋盘", substring = true)
            .fetchSemanticsNodes().first().boundsInRoot
        val aiBar = compose.onNodeWithTag("home_ai_bar").fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("glass_bottom_bar").fetchSemanticsNode().boundsInRoot
        println(
            "REDESIGN_HOME boardTop=${"%.1f".format(dp(board.top))}dp " +
                "board=${"%.1f".format(dp(board.width))}x${"%.1f".format(dp(board.height))}dp " +
                "aiBarGap=${"%.1f".format(dp(aiBar.top - board.bottom))}dp " +
                "barHeight=${"%.1f".format(dp(bar.height))}dp gap=${"%.1f".format(dp(bar.top - board.bottom))}dp"
        )
        assert(board.top < 300f * compose.activity.resources.displayMetrics.density) {
            "棋盘应在首屏上半区可见"
        }
        assert(aiBar.top >= board.bottom) {
            "AI 长条应位于棋盘下方"
        }
        assert(bar.height <= 60f * compose.activity.resources.displayMetrics.density) {
            "底栏高度应收敛在约 58dp 内"
        }
        capture("redesign-home-308x672.png")

        // 右上角思考档位小胶囊 → 悬浮展开窗口
        compose.onNodeWithTag("home_tier_button").performClick()
        waitTag("tier_popup")
        waitText("中 · 约 3 秒")
        assert(compose.onAllNodesWithText("预算详情", substring = true).fetchSemanticsNodes().isEmpty()) {
            "档位窗口已精简，不再展示预算详情清单"
        }
        assert(compose.onAllNodesWithText("主力 Rapfi", substring = true).fetchSemanticsNodes().isEmpty()) {
            "档位窗口不再展示引擎明细"
        }
        capture("redesign-tier-detail-308x672.png")
        compose.onNodeWithContentDescription("关闭档位窗口").performClick()
        waitNoTag("tier_popup")

        // 棋盘下方 AI 长条 → 全屏问棋页
        compose.onNodeWithTag("home_ai_bar").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat_page").fetchSemanticsNodes().isNotEmpty()
        }
        waitText("问棋")
        capture("redesign-chat-308x672.png")
        pressBack()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat_page").fetchSemanticsNodes().isEmpty()
        }

        compose.onNodeWithText("分析").performClick()
        waitText("棋局分析")
        waitTag("analysis_section_segmented")
        waitTag("liquid_segmented_indicator")
        assert(compose.onAllNodesWithContentDescription("分析页菜单").fetchSemanticsNodes().isEmpty())
        assert(compose.onAllNodesWithText("换档位").fetchSemanticsNodes().isEmpty()) {
            "分析页只能保留一个档位入口"
        }
        capture("redesign-analysis-308x672.png")

        // 液态分段控件真实切换：胶囊位置语义连续推进到对应槽位，内容正常切换
        compose.onNodeWithText("棋局复盘").performClick()
        compose.waitUntil(5_000) {
            liquidIndicatorPos()?.let { it > 0.98f } == true
        }
        compose.waitForIdle()
        capture("redesign-analysis-review-segmented-308x672.png")

        compose.onNodeWithText("AI 教练").performClick()
        compose.waitUntil(5_000) {
            liquidIndicatorPos()?.let { it > 1.98f } == true
        }
        compose.waitForIdle()

        compose.onNodeWithText("模型").performClick()
        waitText("语言模型")
        waitText("协作分工")
        assert(compose.onAllNodesWithText("尚无真实分析结果").fetchSemanticsNodes().isEmpty()) {
            "模型技术明细默认应折叠，不再把调试字段铺满首屏"
        }
        capture("redesign-models-308x672.png")
        compose.onNodeWithText("棋力引擎").performClick()
        compose.waitUntil(5_000) {
            liquidIndicatorPos()?.let { it > 0.98f } == true
        }
        compose.waitForIdle()
        capture("redesign-models-engines-segmented-308x672.png")

        compose.onNodeWithText("设置").performClick()
        waitText("外观与显示")
        waitText("对局说明")
        assert(compose.onAllNodesWithContentDescription("更多菜单").fetchSemanticsNodes().isEmpty())
        assert(compose.onAllNodesWithText("常用配置与真实运行策略").fetchSemanticsNodes().isEmpty())
        capture("redesign-settings-308x672.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun captureMainstreamViewport() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitTag("home_ai_bar")
        waitTag("home_tier_button")
        capture("redesign-home-360x800.png")
    }

    @Test
    fun tierSliderKeepsTrackingAfterFingerLeavesTrack() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitTag("home_tier_button")
        compose.onNodeWithTag("home_tier_button").performClick()
        waitTag("tier_popup")
        waitText("中 · 约 3 秒")

        // 按住滑杆后，手指竖直移出轨道很远仍应持续跟手到最右端 Ultra Max。
        fun sliderNode(description: String): androidx.compose.ui.test.SemanticsNodeInteraction {
            val all = compose.onAllNodesWithContentDescription(description, useUnmergedTree = true)
            val nodes = all.fetchSemanticsNodes()
            val idx = nodes.indexOfFirst { it.boundsInRoot.width > 300f }.let { if (it < 0) 0 else it }
            println("SLIDER_CANDIDATES[$description]=" + nodes.map { it.boundsInRoot.toString() } + " pick=$idx")
            return all[idx]
        }
        sliderNode("思考档位 中").performTouchInput {
            down(center)
            moveTo(Offset(width * 0.98f, height + 220f), delayMillis = 40)
            up()
        }
        waitTextContains("Ultra Max ·")
        compose.onNodeWithContentDescription("思考档位：Ultra Max")
        val popupBounds = compose.onNodeWithTag("tier_popup").fetchSemanticsNode().boundsInRoot
        val titleBounds = compose.onNodeWithText("Ultra Max · 约 60–120 秒起").fetchSemanticsNode().boundsInRoot
        val closeBounds = compose.onNodeWithContentDescription("关闭档位窗口").fetchSemanticsNode().boundsInRoot
        assert(titleBounds.right <= closeBounds.left) { "加粗标题不得挤进关闭按钮或被省略" }
        val ultraTickBounds = compose.onAllNodesWithContentDescription("思考档位 Ultra Max", useUnmergedTree = true)
            .fetchSemanticsNodes().minByOrNull { it.boundsInRoot.height }?.boundsInRoot
        assert(ultraTickBounds != null && ultraTickBounds.left >= popupBounds.left && ultraTickBounds.right <= popupBounds.right) {
            "Ultra Max 长刻度必须完整落在弹层可视范围内"
        }
        capture("redesign-tier-ultramax-308x672.png")
        assert(compose.onAllNodesWithText("强度", substring = true).fetchSemanticsNodes().isEmpty())

        // 再从轨道外拖回「中」（25% 厚度位置，约 0.28 宽），仍可回到「中」；确认不是只靠节点命中范围才生效。
        sliderNode("思考档位 Ultra Max").performTouchInput {
            down(center)
            // 先跨过 高/极高 再回到 中，模拟真实连续拖动而非一步到位。
            moveTo(Offset(width * 0.72f, -180f), delayMillis = 30)
            moveTo(Offset(width * 0.28f, -220f), delayMillis = 30)
            up()
        }
        waitText("中 · 约 3 秒")
        compose.onNodeWithContentDescription("关闭档位窗口").performClick()
        waitNoTag("tier_popup")
    }

    /**
     * 回归：问棋页划完/关闭退出时，progress 必须等页面真正离开 composition 后才归零，
     * 不能出现“已经滑出屏幕的页面在退场帧弹回全屏”的单帧闪烁。
     */
    @Test
    fun closingChatNeverFlashesBackToFullChatFrame() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        waitTag("home_ai_bar")
        compose.waitForIdle()

        fun grab(): Bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        fun pixels(b: Bitmap): IntArray = IntArray(b.width * b.height).also {
            b.getPixels(it, 0, b.width, 0, 0, b.width, b.height)
        }
        fun similarity(a: IntArray, b: IntArray, w: Int, h: Int): Float {
            var same = 0
            var total = 0
            var y = 0
            val n = minOf(a.size, b.size)
            while (y < h) {
                var x = 0
                while (x < w) {
                    val i = y * w + x
                    if (i < n) {
                        val pa = a[i]
                        val pb = b[i]
                        if (abs((pa shr 16 and 0xFF) - (pb shr 16 and 0xFF)) <= 8 &&
                            abs((pa shr 8 and 0xFF) - (pb shr 8 and 0xFF)) <= 8 &&
                            abs((pa and 0xFF) - (pb and 0xFF)) <= 8
                        ) same++
                        total++
                    }
                    x += 12
                }
                y += 12
            }
            return if (total == 0) 0f else same.toFloat() / total
        }

        val homeBmp = grab()
        val frameW = homeBmp.width
        val frameH = homeBmp.height
        val homePx = pixels(homeBmp)
        homeBmp.recycle()

        compose.onNodeWithTag("home_ai_bar").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat_page").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        val chatBmp = grab()
        val chatPx = pixels(chatBmp)
        chatBmp.recycle()

        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithContentDescription("返回")[0]
            .performSemanticsAction(SemanticsActions.OnClick)

        var sawUnderlyingHome = false
        var flashFrame = -1
        val trace = mutableListOf<String>()
        repeat(36) { frameIndex ->
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            val b = grab()
            val px = pixels(b)
            val homeSim = similarity(px, homePx, frameW, frameH)
            val chatSim = similarity(px, chatPx, frameW, frameH)
            trace += "f$frameIndex home=$homeSim chat=$chatSim"
            if (homeSim > 0.84f) sawUnderlyingHome = true
            if (sawUnderlyingHome && chatSim > 0.88f && flashFrame < 0) {
                flashFrame = frameIndex
                val out = File(shotsDir, "back-flash-frame.png")
                FileOutputStream(out).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            b.recycle()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        println("CHAT_CLOSE_FRAME_TRACE=" + trace.joinToString(" | "))
        assert(flashFrame < 0) { "关闭问棋页时出现回弹闪帧：frame=$flashFrame（截图 back-flash-frame.png）" }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat_page").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun directEntriesAndExpandableModelDetailsSurviveOverflowRemoval() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()

        compose.onNodeWithContentDescription("重新选择执棋方").performClick()
        waitText("AI 执黑 · 我选首手")
        compose.onNodeWithContentDescription("关闭").performClick()
        waitNoText("AI 执黑 · 我选首手")

        compose.onNodeWithText("专业分析").performClick()
        waitText("对局模式")
        compose.onNodeWithContentDescription("关闭").performClick()
        waitNoText("对局模式")

        compose.onNodeWithText("模型").performClick()
        waitText("协作分工")
        compose.onAllNodesWithContentDescription("技术详情", substring = true)
            .fetchSemanticsNodes().first()
        compose.onAllNodesWithContentDescription("技术详情", substring = true)[0]
            .performSemanticsAction(SemanticsActions.OnClick)
        waitText("SHA-256")

        compose.onNodeWithText("设置").performClick()
        waitText("通用")
        compose.onNodeWithText("对局说明").performSemanticsAction(SemanticsActions.OnClick)
        waitText("双模式 · 棋盘交互 · 离线与事实边界")
        compose.onNodeWithContentDescription("关闭").performClick()
        waitText("通用")

        // 设置二级页仍由应用逐层返回，不能因一级页放开 Back-to-Home 而直接退桌面。
        compose.onNodeWithText("外观与显示").performClick()
        waitText("主题、玻璃材质与动态效果")
        assert(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        pressBack()
        waitText("通用")
        assert(!compose.activity.isFinishing && !compose.activity.isDestroyed)
    }

    /** 四个一级页都不得被应用拦截或硬跳对局；系统桌面动画本身需真机验收。 */
    @Test
    fun nonHomeRootBackIsNotInterceptedOrRedirectedToMatch() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()

        val pages = listOf(
            Triple("分析", "棋局分析", "分析"),
            Triple("模型", "语言模型", "模型"),
            Triple("设置", "通用", "设置"),
            Triple("对局", "纸上五子棋", "对局"),
            Triple("模型", "语言模型", "模型"),
        )
        for ((tab, marker, pageName) in pages) {
            compose.onNodeWithText(tab).performClick()
            waitText(marker)
            compose.waitForIdle()
            assert(!compose.activity.onBackPressedDispatcher.hasEnabledCallbacks()) {
                "一级${pageName}页仍存在启用中的应用内返回回调"
            }
        }
        pressBack()

        // Robolectric 的无回调系统 Back-to-Home 可能不执行 finishing；若仍存活，必须停留在模型页而非闪回对局。
        if (!compose.activity.isFinishing && !compose.activity.isDestroyed) {
            waitText("语言模型")
            assert(compose.onAllNodesWithText("纸上五子棋").fetchSemanticsNodes().isEmpty()) {
                "一级模型页返回闪回对局"
            }
        }
    }
}