package com.papergomoku

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.EngineAssets
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.service.BenchmarkStore
import com.papergomoku.service.EngineTestRecord
import com.papergomoku.service.LlmBenchmarkStore
import com.papergomoku.service.LlmTestRecord
import com.papergomoku.settings.ProSettings
import com.papergomoku.v3.settings.SettingsClearKind
import com.papergomoku.v3.settings.SettingsController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * M5 设置控制器单元测试：真实读取/写入既有 SharedPreferences 与私有目录，验证无假状态。
 * Robolectric 单元测试，不涉及真机截图或真实引擎推理。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsControllerTest {
    private lateinit var app: Context
    private lateinit var pro: ProSettings

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        pro = ProSettings(app)
        pro.clearAll()
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "llm-models").deleteRecursively()
        File(app.filesDir, "rapfi").deleteRecursively()
        app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    @Test
    fun settingsControllerPersistsAllExistingKeysAndRefreshesRealState() {
        val controller = SettingsController(app)
        assertEquals(AnalysisTier.STANDARD, controller.ui.tier)
        assertTrue(controller.ui.autoResourceMode)
        assertEquals(GameState.BLACK, controller.ui.analyzeColor)
        assertEquals(GameState.BLACK, controller.ui.entryColor)

        controller.setTier(AnalysisTier.HIGH)
        controller.setAnalyzeColor(GameState.WHITE)
        controller.setEntryColor(GameState.WHITE)
        controller.setAutoResourceMode(false)
        controller.setVerifierEnabled("pentazen", false)
        controller.setVerifierEnabled("blupig", true)
        controller.setModelEnabled(ModelCatalog.DEEPSEEK_ID, false)
        controller.setModelEnabled(ModelCatalog.QWEN_ID, true)

        val raw = app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE)
        assertEquals(AnalysisTier.HIGH, ProSettings(app).tier)
        assertEquals("HIGH", raw.getString("analysis_tier", null))
        assertEquals(GameState.WHITE, ProSettings(app).analyzeColor)
        assertEquals(GameState.WHITE, raw.getInt("analyze_color", -1))
        assertEquals(GameState.WHITE, ProSettings(app).entryColor)
        assertEquals(false, raw.getBoolean("auto_resource_mode", true))
        assertFalse(raw.getBoolean("verifier_pentazen", true))
        assertTrue(raw.getBoolean("verifier_blupig", false))
        assertFalse(raw.getBoolean("model_${ModelCatalog.DEEPSEEK_ID}", true))
        assertTrue(raw.getBoolean("model_${ModelCatalog.QWEN_ID}", false))

        val refreshed = controller.ui
        assertEquals(AnalysisTier.HIGH, refreshed.tier)
        assertEquals(GameState.WHITE, refreshed.analyzeColor)
        assertEquals(GameState.WHITE, refreshed.entryColor)
        assertFalse(refreshed.autoResourceMode)
        assertEquals(false, refreshed.verifierStates["pentazen"])
        assertEquals(true, refreshed.verifierStates["blupig"])
        assertEquals(false, refreshed.modelEnabledStates[ModelCatalog.DEEPSEEK_ID])
        assertEquals(true, refreshed.modelEnabledStates[ModelCatalog.QWEN_ID])

        // 重新构造控制器等价于重新进入页面/重启进程：全部从原 key 读回。
        val again = SettingsController(app)
        assertEquals(AnalysisTier.HIGH, again.ui.tier)
        assertEquals(GameState.WHITE, again.ui.analyzeColor)
        assertEquals(GameState.WHITE, again.ui.entryColor)
        assertFalse(again.ui.autoResourceMode)
        assertEquals(false, again.ui.verifierStates["pentazen"])
        assertEquals(false, again.ui.modelEnabledStates[ModelCatalog.DEEPSEEK_ID])
    }

    @Test
    fun autoResourceModeOverridesManualFlagsWithoutDestroyingStoredValues() {
        pro.autoResourceMode = false
        pro.setVerifierEnabled("pentazen", false)
        pro.setModelEnabled(ModelCatalog.MINICPM_ID, false)
        val controller = SettingsController(app)
        assertFalse(controller.ui.autoResourceMode)
        assertEquals(false, controller.ui.verifierStates["pentazen"])
        assertEquals(false, controller.ui.modelEnabledStates[ModelCatalog.MINICPM_ID])

        controller.setAutoResourceMode(true)
        // 自动模式下真实生效值由门控与模式决定：isVerifierEnabled/isModelEnabled 反映有效值 true。
        assertEquals(true, controller.ui.verifierStates["pentazen"])
        assertEquals(true, controller.ui.modelEnabledStates[ModelCatalog.MINICPM_ID])
        // 手动偏好仍原样保留在既有 key，切回手动后恢复。
        val raw = app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE)
        assertFalse(raw.getBoolean("verifier_pentazen", true))
        assertFalse(raw.getBoolean("model_${ModelCatalog.MINICPM_ID}", true))

        controller.setAutoResourceMode(false)
        assertEquals(false, controller.ui.verifierStates["pentazen"])
        assertEquals(false, controller.ui.modelEnabledStates[ModelCatalog.MINICPM_ID])
    }

    @Test
    fun manualModeGuardsRejectChangesWhenAuto() {
        val controller = SettingsController(app)
        assertTrue(controller.ui.autoResourceMode)
        controller.setVerifierEnabled("pentazen", false)
        controller.setModelEnabled(ModelCatalog.QWEN_ID, false)
        assertTrue("自动模式下手动开关操作必须被拒绝并提示", controller.ui.noticeIsError)
        assertTrue(controller.ui.verifierStates["pentazen"] == true)
        assertTrue(controller.ui.modelEnabledStates[ModelCatalog.QWEN_ID] == true)
        val raw = app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE)
        assertTrue(raw.getBoolean("verifier_pentazen", true))
        assertTrue(raw.getBoolean("model_${ModelCatalog.QWEN_ID}", true))
    }

    @Test
    fun clearBenchmarkRecordsRemovesOnlyFourKeysAndKeepsOtherSettings() {
        pro.tier = AnalysisTier.EXTRA_HIGH
        pro.analyzeColor = GameState.WHITE
        pro.entryColor = GameState.BLACK
        pro.autoResourceMode = false
        pro.setVerifierEnabled("blupig", false)
        pro.setModelEnabled(ModelCatalog.QWEN_ID, false)
        BenchmarkStore.save(
            pro,
            listOf(
                EngineTestRecord(
                    "rapfi", "Rapfi", "0.44.01", "15×15", 3, 5, 120L, "固定测试", 123456L,
                ),
            ),
        )
        LlmBenchmarkStore.save(
            pro,
            listOf(
                LlmTestRecord(
                    ModelCatalog.QWEN_ID, "Qwen", true, true, 0, 1000L, 20.0, 1000L, "测试摘要", 123456L,
                ),
            ),
        )
        val controller = SettingsController(app)
        assertEquals(1, controller.ui.engineBenchCount)
        assertEquals(1, controller.ui.llmBenchCount)
        val raw = app.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE)
        assertNotNull(raw.getString("last_benchmark_json", null))
        assertNotNull(raw.getString("last_llm_benchmark_json", null))

        val precheck = controller.precheckClear(SettingsClearKind.CLEAR_BENCHMARKS)
        assertNull(precheck)
        assertTrue(controller.performClear(SettingsClearKind.CLEAR_BENCHMARKS))

        assertNull(raw.getString("last_benchmark_json", null))
        assertNull(raw.getString("last_llm_benchmark_json", null))
        assertFalse(raw.contains("last_benchmark_at"))
        assertFalse(raw.contains("last_llm_benchmark_at"))
        assertTrue(BenchmarkStore.load(pro).isEmpty())
        assertTrue(LlmBenchmarkStore.load(pro).isEmpty())
        // 其他设置与格式保持不变。
        assertEquals(AnalysisTier.EXTRA_HIGH, ProSettings(app).tier)
        assertEquals(GameState.WHITE, ProSettings(app).analyzeColor)
        assertEquals(GameState.BLACK, ProSettings(app).entryColor)
        assertFalse(ProSettings(app).autoResourceMode)
        assertFalse(raw.getBoolean("verifier_blupig", true))
        assertFalse(raw.getBoolean("model_${ModelCatalog.QWEN_ID}", true))
        assertEquals("没有可清除的实测记录", controller.precheckClear(SettingsClearKind.CLEAR_BENCHMARKS))
    }

    @Test
    fun clearPartialAndTempCacheNeverTouchReadyModelOrEngineFiles() {
        val manager = ModelDownloadManager(app)
        val readySpec = ModelCatalog.models[0]
        val partSpec = ModelCatalog.models[2]
        val readyFile = manager.modelFile(readySpec).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(4096) { 7 })
        }
        val readyMeta = File(manager.modelFile(readySpec).parentFile, "${readySpec.id}.meta").apply {
            writeText(manager.metaSignature(readySpec))
        }
        val partFile = manager.partFile(partSpec).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(2048) { 3 })
        }
        val engineDir = EngineAssets.engineDir(app).apply { mkdirs() }
        val engineFile = File(engineDir, "engine.bin").apply { writeBytes(ByteArray(1024) { 1 }) }
        val cacheFile = File(app.cacheDir, "rapfi-assets-download.zip").apply { writeBytes(ByteArray(512) { 2 }) }

        val controller = SettingsController(app)
        controller.refresh()
        assertEquals(1, controller.ui.modelPartialCount)
        assertEquals(2048L, controller.ui.partialBytes)
        assertTrue(controller.ui.cacheBytes >= 512L)
        assertNull(controller.precheckClear(SettingsClearKind.CLEAR_PARTIAL_MODELS))
        assertNull(controller.precheckClear(SettingsClearKind.CLEAR_CACHE))

        assertTrue(controller.performClear(SettingsClearKind.CLEAR_PARTIAL_MODELS))
        assertFalse("只删除 .part 临时文件", partFile.exists())
        assertTrue("已校验模型文件不得被删除", readyFile.exists())
        assertTrue("模型校验 meta 不得被删除", readyMeta.exists())
        assertEquals("没有未完成的下载缓存（.part）", controller.precheckClear(SettingsClearKind.CLEAR_PARTIAL_MODELS))

        assertTrue(controller.performClear(SettingsClearKind.CLEAR_CACHE))
        assertFalse(cacheFile.exists())
        assertTrue("Rapfi 引擎资源不得被缓存清理删除", engineFile.exists())
        assertTrue(readyFile.exists())
        assertEquals("应用临时缓存为空", controller.precheckClear(SettingsClearKind.CLEAR_CACHE))
    }

    @Test
    fun clearSavedGamePrecheckRejectsEmptyBoardAndWorksForSavedAutoGame() {
        val prefs = app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE)
        val controller = SettingsController(app)
        // Controller 无 MatchController 时无法清棋局，如实拒绝而不伪造。
        assertNotNull(controller.precheckClear(SettingsClearKind.CLEAR_GAME))
        assertFalse(controller.performClear(SettingsClearKind.CLEAR_GAME))

        // 保存一个真实的 V2 game_state：12 列×18 行，2 手，AI 执白。
        val state = GameState(cols = 12, rows = 18).apply {
            toMove = GameState.BLACK
            place(5, 5, GameState.BLACK)
            place(6, 6, GameState.WHITE)
            toMove = GameState.BLACK
        }
        prefs.edit().putString("game_state", state.serialize()).putInt("my_color", GameState.WHITE).commit()
        val fresh = SettingsController(app)
        assertEquals(12, fresh.ui.savedCols)
        assertEquals(18, fresh.ui.savedRows)
        assertEquals(2, fresh.ui.savedStones)
        assertEquals(GameState.WHITE, fresh.ui.savedMyColor)
        assertEquals("当前没有可清除的棋局", fresh.precheckClear(SettingsClearKind.CLEAR_GAME))
    }

    @Test
    fun appVersionComesFromPackageManagerOrDefaultsToCurrentRelease() {
        val ui = SettingsController(app).ui
        @Suppress("DEPRECATION")
        val pkgInfo = app.packageManager.getPackageInfo(app.packageName, 0)
        assertEquals(pkgInfo.versionCode.toLong(), ui.appVersionCode)
        assertTrue(ui.appVersionName == pkgInfo.versionName)
        assertEquals("com.papergomoku", app.packageName)
        assertNotNull(ui.resourceSnapshot)
        assertTrue(ui.suggestedThreads >= 1)
    }
}