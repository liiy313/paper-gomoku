package com.papergomoku

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.service.ProStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 用真实 x64 Rapfi 二进制逐档运行 ProAnalysisOrchestrator，验证五档搜索预算确实生效。
 * 环境变量：RAPFI_TEST_BINARY、RAPFI_TEST_ENGINE_DIR（含 config.toml 与 NNUE 权重）。
 * 无真实引擎时自动跳过，不伪造任何耗时或深度。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V3TierBudgetRealTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun env(name: String): String? = System.getenv(name) ?: System.getProperty(name.lowercase())

    @Before
    fun setUp() {
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_llm", Context.MODE_PRIVATE).edit().clear().commit()
        ProStore.result = null
        EngineAssets.testReadyOverride = true
    }

    @After
    fun tearDown() {
        EngineAssets.testReadyOverride = null
    }

    private fun board(): GameState = GameState(15, 15).apply {
        // 开局单子：没有可立即搜索出的必胜/必防战术，能完整观察各档搜索预算
        place(7, 7, GameState.BLACK)
        toMove = GameState.WHITE
    }

    @Test
    fun allFiveTiersUseRealRapfiSearchBudgets() = runBlocking {
        val binary = env("RAPFI_TEST_BINARY")?.let(::File)?.takeIf { it.isFile && it.canExecute() }
        val engineDir = env("RAPFI_TEST_ENGINE_DIR")?.let(::File)?.takeIf { it.isDirectory }
        assumeTrue("需要真实 Rapfi 二进制与引擎目录", binary != null && engineDir != null)
        val orchestrator = ProAnalysisOrchestrator(
            context = app,
            primary = RapfiEngine(app, binaryOverride = binary!!, engineDirOverride = engineDir!!),
            verifiers = emptyList(),
        )
        val out = env("FIVE_TIER_EVIDENCE")?.let(::File)
        out?.parentFile?.mkdirs()
        out?.writeText("tier,label,primaryBudgetMs,alternativeBudgetMs,verifierBudgetMs,maxDepth,llmStage,actualTotalMs,primaryDepth,primaryNodes,candidates,resourceNote\n")
        val minimumObserved = mapOf(
            AnalysisTier.INSTANT to 500L,
            AnalysisTier.STANDARD to 1_400L,
            AnalysisTier.HIGH to 3_000L,
            AnalysisTier.EXTRA_HIGH to 9_000L,
            AnalysisTier.ULTRA_MAX to 15_000L,
        )
        for (tier in AnalysisTier.entries) {
            val result = orchestrator.analyze(board(), tier)
            val primary = result.engineOpinions.first()
            val elapsed = result.elapsedMsTotal
            val line = listOf(
                tier.name, tier.label, tier.rapfiPrimaryMs, tier.rapfiAlternativesMs.joinToString("/"),
                tier.verifierTimeMs, tier.maxDepth, tier.llmStage.name, elapsed,
                (primary.depth ?: 0), (primary.nodes ?: 0), result.candidates.size,
                result.resourceNote.replace(",", "，").replace("\n", " "),
            ).joinToString(",")
            println("FIVE_TIER_REAL=$line")
            out?.appendText(line + "\n")
            assertTrue("${tier.label}: Rapfi 必须给出真实坐标", primary.available && primary.x != null && primary.y != null)
            assertTrue("${tier.label}: 必须返回真实搜索深度", (primary.depth ?: 0) > 0)
            assertTrue("${tier.label}: 必须有真实候选", result.candidates.isNotEmpty())
            val min = minimumObserved.getValue(tier)
            assertTrue(
                "${tier.label}: 实际耗时 ${elapsed}ms 低于该档最低预算观测阈值 ${min}ms（预算 ${tier.rapfiPrimaryMs}ms）",
                elapsed >= min,
            )
        }
        Unit
    }
}