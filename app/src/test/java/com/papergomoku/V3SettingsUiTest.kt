package com.papergomoku

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.EngineAssets
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.Strength
import com.papergomoku.service.BenchmarkStore
import com.papergomoku.service.EngineTestRecord
import com.papergomoku.service.LlmBenchmarkStore
import com.papergomoku.service.LlmTestRecord
import com.papergomoku.service.ProStore
import com.papergomoku.settings.ProSettings
import com.papergomoku.v3.ShellActivity
import com.papergomoku.v3.models.ModelsController
import com.papergomoku.v3.pages.settingsConfirmCopy
import com.papergomoku.v3.settings.SettingsClearKind
import com.papergomoku.v3.settings.SettingsController
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.MotionMode
import com.papergomoku.v3.theme.PaperThemeMode
import com.papergomoku.v3.theme.PaperUiPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * M5 设置页交互与生效测试（Robolectric + Compose，真实 Activity/SharedPreferences/文件系统）。
 * 不调用真实引擎或模型文件；真实三引擎/三模型回归由既有 M3/M4 集成测试覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.junit.Ignore("旧版 UI 契约已由 4.0.0 消费级重设计取代；新验收见 V3RedesignVisualTest")
class V3SettingsUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ShellActivity>()

    private val app: Context get() = compose.activity.applicationContext

    @Before
    fun cleanState() {
        ProSettings(app).clearAll()
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        PaperUiPreferences(app).run {
            saveTheme(PaperThemeMode.LIGHT)
            saveGlass(GlassMode.FULL)
            saveMotion(MotionMode.SYSTEM)
        }
        File(app.filesDir, "llm-models").deleteRecursively()
        File(app.filesDir, "rapfi").deleteRecursively()
        app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        ProStore.clearAnalysisForBoardChange()
    }

    // ------------------------------------------------------------ helpers

    private fun waitText(text: String, timeoutMs: Long = 8_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(15)
        }
        throw AssertionError("等待文本超时：$text")
    }

    private fun waitContains(text: String, timeoutMs: Long = 8_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(15)
        }
        throw AssertionError("等待包含文本超时：$text")
    }

    private fun waitGone(text: String, timeoutMs: Long = 8_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) return
            Thread.sleep(15)
        }
        throw AssertionError("等待文本消失超时：$text")
    }

    private fun hasText(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun dismissInitialSideSheetIfOpen() {
        compose.waitForIdle()
        val closeNodes = compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes()
        if (closeNodes.isNotEmpty()) {
            compose.onAllNodesWithContentDescription("关闭")[closeNodes.lastIndex].performClick()
            compose.waitForIdle()
        }
    }

    private fun openSettings() {
        waitText("纸上五子棋")
        dismissInitialSideSheetIfOpen()
        compose.onNodeWithText("设置").performClick()
        waitText("现有 V2 功能入口")
    }

    private fun clickText(text: String, scroll: Boolean = true) {
        waitText(text)
        val node = compose.onNodeWithText(text)
        if (scroll) runCatching { node.performScrollTo() }
        node.performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun clickTextAt(text: String, index: Int) {
        val node = compose.onAllNodesWithText(text)[index]
        runCatching { node.performScrollTo() }
        node.performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun clickDescription(desc: String, scroll: Boolean = true) {
        val deadline = System.nanoTime() + 8_000L * 1_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()) break
            Thread.sleep(15)
        }
        val node = compose.onNodeWithContentDescription(desc)
        if (scroll) runCatching { node.performScrollTo() }
        node.performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun back() {
        compose.onNodeWithContentDescription("返回").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    // ------------------------------------------------------------ tests

    @Test
    fun settingsHomeShowsAllGroupsAndRealState() {
        openSettings()
        listOf(
            "外观与显示", "对局与规则", "AI 与分析", "性能与资源",
            "模型管理", "数据与隐私", "关于与版本", "现有 V2 功能入口",
        ).forEach { assertTrue("缺少设置入口：$it", compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()) }
        assertTrue("首页应展示真实模型安装状态", hasText("已安装 0/3"))
        assertTrue(hasText("15×15"))
        assertTrue(hasText("Standard"))
        assertEquals(PaperThemeMode.LIGHT, PaperUiPreferences(compose.activity).load().themeMode)
    }

    @Test
    fun appearanceSubpagePersistsLightDarkSystemGlassMotionAndReset() {
        openSettings()
        clickText("外观与显示")
        waitText("主题")
        val prefs = PaperUiPreferences(compose.activity)

        clickText("深色")
        assertEquals(PaperThemeMode.DARK, prefs.load().themeMode)
        clickTextAt("跟随系统", 0)
        assertEquals(PaperThemeMode.SYSTEM, prefs.load().themeMode)
        clickText("浅色")
        assertEquals(PaperThemeMode.LIGHT, prefs.load().themeMode)

        clickText("关闭")
        assertEquals(GlassMode.OFF, prefs.load().glassMode)
        assertTrue(hasText("已关闭玻璃"))
        clickText("均衡")
        assertEquals(GlassMode.BALANCED, prefs.load().glassMode)
        clickTextAt("完整", 0)
        assertEquals(GlassMode.FULL, prefs.load().glassMode)

        clickText("精简")
        assertEquals(MotionMode.REDUCED, prefs.load().motionMode)
        clickTextAt("跟随系统", 1)
        assertEquals(MotionMode.SYSTEM, prefs.load().motionMode)
        clickTextAt("完整", 1)
        assertEquals(MotionMode.FULL, prefs.load().motionMode)

        clickText("恢复默认外观")
        assertEquals(PaperThemeMode.LIGHT, prefs.load().themeMode)
        assertEquals(GlassMode.FULL, prefs.load().glassMode)
        assertEquals(MotionMode.SYSTEM, prefs.load().motionMode)
        assertTrue(hasText("已恢复默认外观"))
    }

    @Test
    fun gameRulesBoardSizeAppliesAndDoesNotOpenSideSheet() {
        openSettings()
        clickText("对局与规则")
        waitText("棋盘尺寸")
        clickText("修改尺寸")
        waitText("12×18 矩形")
        compose.onNodeWithText("12×18 矩形").performSemanticsAction(SemanticsActions.OnClick)
        waitText("当前设置：12 列 × 18 行")
        clickText("应用尺寸", scroll = false)
        waitGone("当前设置：12 列 × 18 行")

        val mc = compose.activity.matchControllerForTest
        assertEquals(12, mc.ui.cols)
        assertEquals(18, mc.ui.rows)
        assertTrue("设置页修改尺寸后不应弹出执棋方选择弹层", compose.onAllNodesWithText("AI 执黑 · 先手").fetchSemanticsNodes().isEmpty())
        val saved = GameState.deserialize(
            app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).getString("game_state", null),
        )
        assertNotNull(saved)
        assertEquals(12, saved!!.cols)
        assertEquals(18, saved.rows)
        waitContains("12 列 × 18 行")
    }

    @Test
    fun gameRulesModeSwitchToAutoRequiresConfirmAndClearsOnlyOnConfirm() {
        openSettings()
        clickText("对局与规则")
        clickText("专业分析")
        val mc = compose.activity.matchControllerForTest
        assertTrue(mc.ui.proMode)
        assertTrue(ProSettings(app).proMode)

        compose.runOnUiThread {
            mc.onBoardTapped(7, 7)
            mc.onBoardTapped(8, 8)
        }
        compose.waitForIdle()
        assertEquals(2, mc.ui.stoneCount)
        val savedCountBefore = mc.ui.stoneCount

        clickText("全自动代脑")
        waitText("切换为全自动代脑")
        waitText("清空并切换")
        assertTrue("确认前不得清空棋局", mc.ui.proMode && mc.ui.stoneCount == savedCountBefore)
        assertTrue(ProSettings(app).proMode)

        clickText("取消", scroll = false)
        waitGone("清空并切换")
        assertTrue("取消后保持专业模式与棋子", mc.ui.proMode && mc.ui.stoneCount == savedCountBefore)

        clickText("全自动代脑")
        waitText("清空并切换")
        clickText("清空并切换", scroll = false)
        waitGone("清空并切换")
        assertFalse(mc.ui.proMode)
        assertEquals(0, mc.ui.stoneCount)
        assertEquals(0, mc.ui.myColor)
        assertFalse(ProSettings(app).proMode)
        assertTrue("设置页切回全自动不得意外拉起执棋方弹层", compose.onAllNodesWithText("AI 执黑 · 先手").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun gameRulesStrengthAppliesInAutoAndIsReadOnlyInPro() {
        openSettings()
        clickText("对局与规则")
        waitText("AI 强度（全自动）")
        clickText("强力")
        val mc = compose.activity.matchControllerForTest
        assertEquals(Strength.STRONG, mc.ui.strength)
        assertEquals(Strength.STRONG, ProSettings(app).let { _ ->
            GameState.deserialize(app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).getString("game_state", null))?.strength
        })

        compose.runOnUiThread { mc.switchToProMode() }
        compose.waitForIdle()
        waitContains("专业分析模式下不调整强度")
        assertFalse("专业模式不得出现可点击的强度分段", compose.onAllNodesWithText("最强").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun aiAnalysisTierAndColorsPersistAndSyncRealControllers() {
        openSettings()
        clickText("AI 与分析")
        waitText("默认分析档位")
        val prefs = ProSettings(app)
        val ac = compose.activity.analysisControllerForTest
        val mc = compose.activity.matchControllerForTest

        clickDescription("思考档位 高")
        assertEquals(AnalysisTier.HIGH, prefs.tier)
        assertEquals(AnalysisTier.HIGH, ac.ui.tier)
        assertTrue(hasText("默认分析档位已设为 High"))

        // 第 1 个「白棋」为专业分析方，第 2 个为默认录入颜色。
        val whiteNodes = compose.onAllNodesWithText("白棋")
        assertTrue("分析方与录入色应有两个白棋选项", whiteNodes.fetchSemanticsNodes().size >= 2)
        whiteNodes[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(GameState.WHITE, prefs.analyzeColor)
        assertEquals(GameState.WHITE, ac.ui.analyzingColor)

        consumeOnClick(compose.onAllNodesWithText("白棋")[1])
        assertEquals(GameState.WHITE, prefs.entryColor)
        assertEquals(GameState.WHITE, ac.ui.editColor)

        // 专业模式下：档位/分析方/录入颜色同时驱动 MatchController 与 AnalysisController。
        compose.runOnUiThread { mc.switchToProMode() }
        compose.waitForIdle()
        clickDescription("思考档位 极高")
        waitContains("当前思考档位：极高 · Extra High")
        assertEquals(AnalysisTier.EXTRA_HIGH, prefs.tier)
        assertEquals(AnalysisTier.EXTRA_HIGH, ac.ui.tier)
        assertEquals(AnalysisTier.EXTRA_HIGH, mc.ui.proTier)

        consumeOnClick(compose.onAllNodesWithText("黑棋")[0])
        compose.waitForIdle()
        assertEquals(GameState.BLACK, prefs.analyzeColor)
        assertEquals(GameState.BLACK, ac.ui.analyzingColor)
        assertEquals(GameState.BLACK, mc.ui.proAnalyzeColor)

        // 重新创建控制器读取原 key，确认持久化格式未变。
        val fresh = SettingsController(app)
        assertEquals(AnalysisTier.EXTRA_HIGH, fresh.ui.tier)
        assertEquals(GameState.BLACK, fresh.ui.analyzeColor)
        assertEquals(GameState.WHITE, fresh.ui.entryColor)
    }

    private fun consumeOnClick(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    @Test
    fun resourcesSubpageShowsRealSnapshotAndHandlesManualToggles() {
        openSettings()
        clickText("性能与资源")
        waitText("资源调度模式")
        waitText("实时资源状态")
        assertTrue("应展示真实 SystemMonitor 字段（不是编造数据）", hasText("可用内存"))
        assertTrue(hasText("建议并行"))
        val prefs = ProSettings(app)

        // 自动模式下 Switch 不可操作。
        compose.onNodeWithContentDescription("开关 PentaZen").assertIsNotEnabled()

        clickText("手动模式")
        assertFalse(prefs.autoResourceMode)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("开关 PentaZen").assertIsEnabled()
        compose.onNodeWithContentDescription("开关 PentaZen").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertFalse(prefs.isVerifierEnabled("pentazen"))
        assertFalse(app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE).getBoolean("verifier_pentazen", true))

        compose.onNodeWithContentDescription("开关 Qwen").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertFalse(prefs.isModelEnabled(ModelCatalog.QWEN_ID))
        val models = compose.activity.modelsControllerForTest
        val qwenState = models.ui.models.firstOrNull { it.spec.id == ModelCatalog.QWEN_ID }
        assertNotNull(qwenState)
        assertFalse("模型页内存状态应同步为手动停用", qwenState!!.enabled)

        // 切回自动：有效状态为 true，但手动原值不被破坏；再切回手动仍为 false。
        clickText("自动资源调度")
        assertTrue(prefs.autoResourceMode)
        assertTrue(prefs.isVerifierEnabled("pentazen"))
        assertTrue(prefs.isModelEnabled(ModelCatalog.QWEN_ID))
        clickText("手动模式")
        assertFalse(prefs.autoResourceMode)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("开关 PentaZen").assertIsEnabled()
        // Switch 现在应该显示关闭态。
        compose.onNodeWithContentDescription("开关 PentaZen").assertIsOff()
    }

    @Test
    fun dataPrivacyClearsGameAndBenchmarksWithSecondConfirmationAndPreservesOtherData() {
        // 预置真实测试文件与实测记录。
        val manager = ModelDownloadManager(app)
        val readySpec = ModelCatalog.models[0]
        val partSpec = ModelCatalog.models[2]
        val readyFile = manager.modelFile(readySpec).apply { parentFile?.mkdirs(); writeBytes(ByteArray(4096) { 7 }) }
        val partFile = manager.partFile(partSpec).apply { parentFile?.mkdirs(); writeBytes(ByteArray(2048) { 3 }) }
        val engineDir = EngineAssets.engineDir(app).apply { mkdirs() }
        val engineFile = File(engineDir, "engine.bin").apply { writeBytes(ByteArray(1024) { 1 }) }
        val cacheFile = File(app.cacheDir, "rapfi-assets-download.zip").apply { writeBytes(ByteArray(600) { 2 }) }
        val prefs = ProSettings(app)
        BenchmarkStore.save(
            prefs,
            listOf(EngineTestRecord("rapfi", "Rapfi", "0.44.01", "15×15", 3, 5, 100L, "固定测试", 1234L)),
        )
        LlmBenchmarkStore.save(
            prefs,
            listOf(LlmTestRecord(ModelCatalog.QWEN_ID, "Qwen", true, true, 0, 900L, 20.0, 1000L, "摘要", 1234L)),
        )
        val mc = compose.activity.matchControllerForTest
        compose.runOnUiThread {
            mc.switchToProMode()
            mc.onBoardTapped(7, 7)
            mc.onBoardTapped(8, 8)
            compose.activity.settingsControllerForTest.refresh()
            compose.activity.modelsControllerForTest.reloadBenchmarkRecords()
        }
        compose.waitForIdle()
        assertNotNull(compose.activity.modelsControllerForTest.ui.models.firstOrNull { it.spec.id == ModelCatalog.QWEN_ID }?.benchmark)

        openSettings()
        clickText("数据与隐私")
        waitText("本地数据概览")
        waitText("安全清理")
        assertTrue(hasText("引擎 1 条 · 语言模型 1 条"))
        assertTrue(hasText("当前保存棋局"))

        // ---- 清除棋局：取消不删，确认后清空且保留专业模式/设置。
        clickText("清除棋局存档")
        waitText("清除当前棋局")
        waitText("确认清除棋局")
        assertEquals(2, mc.ui.stoneCount)
        clickText("取消", scroll = false)
        waitGone("确认清除棋局")
        assertEquals("取消二次确认后不得清空棋局", 2, mc.ui.stoneCount)
        assertTrue(mc.ui.proMode)

        clickText("清除棋局存档")
        waitText("确认清除棋局")
        clickText("确认清除棋局", scroll = false)
        waitGone("确认清除棋局")
        assertEquals(0, mc.ui.stoneCount)
        assertTrue("清除棋局不应改变专业分析模式", mc.ui.proMode)
        assertTrue(prefs.proMode)

        // ---- 清除实测记录：4 个 key 清空，ModelsController 缓存同步刷新，其他 key 不动。
        clickText("清除实测历史")
        waitText("确认清除实测记录")
        clickText("确认清除实测记录", scroll = false)
        waitGone("确认清除实测记录")
        assertTrue(BenchmarkStore.load(prefs).isEmpty())
        assertTrue(LlmBenchmarkStore.load(prefs).isEmpty())
        val raw = app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE)
        assertFalse(raw.contains("last_benchmark_json"))
        assertFalse(raw.contains("last_llm_benchmark_json"))
        assertTrue(
            "M4 模型页实测缓存应随清理刷新",
            compose.activity.modelsControllerForTest.ui.models.all { it.benchmark == null },
        )

        // ---- 清除未完成下载缓存：只删 .part，不动已下载模型/meta/引擎。
        clickText("清除下载缓存")
        waitText("确认清除下载缓存")
        clickText("确认清除下载缓存", scroll = false)
        waitGone("确认清除下载缓存")
        assertFalse(partFile.exists())
        assertTrue(readyFile.exists())
        assertTrue(engineFile.exists())

        // ---- 清除临时缓存：删 cacheDir 文件，不动引擎/模型/偏好。
        clickText("清除临时缓存")
        waitText("确认清除临时缓存")
        clickText("确认清除临时缓存", scroll = false)
        waitGone("确认清除临时缓存")
        assertFalse(cacheFile.exists())
        assertTrue(engineFile.exists())
        assertTrue(readyFile.exists())
        assertEquals(AnalysisTier.STANDARD, prefs.tier)
    }

    @Test
    fun dataPrivacyDisablesDangerousActionsWithReasonWhenNothingToClear() {
        openSettings()
        clickText("数据与隐私")
        waitText("安全清理")
        assertTrue(hasText("当前没有保存的棋局"))
        assertTrue(hasText("没有未完成的下载缓存"))
        assertTrue(hasText("没有可清除的实测记录"))
        assertTrue(hasText("应用临时缓存为空"))
        assertTrue(compose.onAllNodesWithContentDescription("关闭").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aboutVersionLicensesPrivacyAndDiagnosticsEntryWork() {
        openSettings()
        clickText("关于与版本")
        waitText("纸上五子棋 AI 助手")
        waitContains("版本 3.0.0-m5")
        waitContains("版本号 8")
        waitText("com.papergomoku")
        waitContains("不包含在线更新检查")
        assertFalse(hasText("已是最新版本"))

        clickText("隐私与许可说明")
        waitContains("不登录、无广告")
        clickDescription("关闭", scroll = false)
        waitGone("隐私与许可")

        clickText("开源许可与第三方组件")
        waitText("来自 APK assets/licenses 的真实声明")
        waitContains("Rapfi engine 0.44.01")
        back()
        waitText("关于与版本")

        clickText("引擎与模型诊断")
        compose.waitForIdle()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertNotNull("诊断入口应启动 V2 ManagerActivity", intent)
        assertEquals(com.papergomoku.ui.ManagerActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun legacySubpageStillListsAllFiveV2EntriesAndBackToHome() {
        openSettings()
        clickText("现有 V2 功能入口")
        waitText("导航重构期间所有既有功能保留明确去向，不删除、不隐藏")
        listOf(
            "完整对局 · 全自动代脑", "专业分析工作台", "AI 教练", "整盘复盘", "引擎与模型管理",
        ).forEach { assertTrue("V2 入口不完整：$it", compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()) }
        back()
        waitText("现有 V2 功能入口")
        waitText("模型管理")
    }

    @Test
    fun matchAndThemeSurviveTabSwitchAndRecreation() {
        openSettings()
        clickText("外观与显示")
        clickText("深色")
        assertEquals(PaperThemeMode.DARK, PaperUiPreferences(compose.activity).load().themeMode)

        val mc = compose.activity.matchControllerForTest
        compose.runOnUiThread {
            mc.switchToProMode()
            mc.onBoardTapped(7, 7)
            mc.onBoardTapped(8, 8)
            mc.onBoardTapped(9, 9)
        }
        compose.waitForIdle()
        assertEquals(3, mc.ui.stoneCount)

        compose.onNodeWithText("对局").performClick()
        waitText("纸上五子棋")
        assertEquals("切换页面不得丢失当前棋局", 3, compose.activity.matchControllerForTest.ui.stoneCount)
        assertEquals(PaperThemeMode.DARK, PaperUiPreferences(compose.activity).load().themeMode)

        compose.activityRule.scenario.recreate()
        waitText("纸上五子棋")
        compose.waitForIdle()
        assertEquals("旋转/重建不得丢失当前棋局", 3, compose.activity.matchControllerForTest.ui.stoneCount)
        assertTrue(compose.activity.matchControllerForTest.ui.proMode)
        assertEquals(PaperThemeMode.DARK, PaperUiPreferences(compose.activity).load().themeMode)
    }

    @Test
    fun settingsConfirmCopyMatchesRealCountsForEveryKind() {
        val ui = SettingsController(app).ui.copy(
            savedStones = 7,
            savedCols = 12,
            savedRows = 18,
            modelPartialCount = 2,
            partialBytes = 2048,
            engineBenchCount = 3,
            llmBenchCount = 1,
            cacheBytes = 4096,
        )
        assertEquals("将清除当前保存的 7 手棋局", settingsConfirmCopy(SettingsClearKind.CLEAR_GAME, ui).second)
        assertEquals("清除未完成下载缓存", settingsConfirmCopy(SettingsClearKind.CLEAR_PARTIAL_MODELS, ui).first)
        assertTrue(settingsConfirmCopy(SettingsClearKind.CLEAR_BENCHMARKS, ui).second.contains("3"))
        assertTrue(settingsConfirmCopy(SettingsClearKind.CLEAR_CACHE, ui).second.contains("4.0 KB") || settingsConfirmCopy(SettingsClearKind.CLEAR_CACHE, ui).second.contains("KB"))
    }
}