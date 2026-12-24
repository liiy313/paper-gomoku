package com.papergomoku

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.papergomoku.engine.BlupigEngine
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.PentaZenGroup
import com.papergomoku.engine.PentaZenEngine
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.VerifierSlot
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.service.CoachService
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ProStore
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemSnapshot
import com.papergomoku.v3.analysis.AnalysisController
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.Locale

/**
 * M3 真实引擎与真实本地模型集成测试（Robolectric 宿主环境，非真机）：
 * 依赖宿主 x64 二进制与三模型目录；缺失时条件跳过。
 *   RAPFI_TEST_BINARY / PENTAZEN15_TEST_BINARY / BLUPIG_TEST_BINARY
 *   LLAMA_CLI_TEST_BINARY / LLM_TEST_MODELS_DIR
 *   M3_REAL_EVIDENCE（可选输出文件）
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class V3AnalysisRealIntegrationTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun envFile(name: String): File? = (System.getProperty(name.lowercase().replace('_', '.'))
        ?: System.getenv(name))?.let { File(it) }?.takeIf { it.isFile && it.canExecute() }

    private fun envDir(name: String): File? = (System.getProperty(name.lowercase().replace('_', '.'))
        ?: System.getenv(name))?.let { File(it) }?.takeIf { it.isDirectory }

    private fun prepareModelFile(spec: com.papergomoku.llm.LocalModelSpec, srcDir: File) {
        val dm = ModelDownloadManager(app)
        val dir = File(app.filesDir, "llm-models").apply { mkdirs() }
        val target = File(dir, spec.fileName)
        val source = File(srcDir, spec.fileName)
        if (target.exists() || Files.isSymbolicLink(target.toPath())) target.delete()
        Files.createSymbolicLink(target.toPath(), source.toPath())
        File(dir, "${spec.id}.meta").writeText(dm.metaSignature(spec))
    }

    private fun realOrchestrator(
        richSnapshot: Boolean = true,
        enableAllModels: Boolean = true,
    ): ProAnalysisOrchestrator {
        val rapfi = envFile("RAPFI_TEST_BINARY")!!
        val penta = envFile("PENTAZEN15_TEST_BINARY")!!
        val blupig = envFile("BLUPIG_TEST_BINARY")!!
        val cli = envFile("LLAMA_CLI_TEST_BINARY")!!
        val models = envDir("LLM_TEST_MODELS_DIR")!!
        if (enableAllModels) {
            ModelCatalog.models.forEach { prepareModelFile(it, models) }
        }
        val primary = RapfiEngine(app, binaryOverride = rapfi, engineDirOverride = EngineAssets.engineDir(app))
        val pentaGroup = PentaZenGroup(app, binary15Override = penta)
        val blupigEngine = BlupigEngine(app, binaryOverride = blupig, workDirOverride = app.filesDir)
        val slots = listOf(
            VerifierSlot(
                id = "pentazen", name = PentaZenEngine.ENGINE_NAME,
                version = "0.4.18 · 15×15", role = "独立验证引擎",
                engine = pentaGroup,
                compatibility = { c, r, s, a -> pentaGroup.compatibility(c, r, s, a) },
            ),
            VerifierSlot(
                id = "blupig", name = BlupigEngine.ENGINE_NAME,
                version = "gomoku-git · 15–20路", role = "补充分析引擎",
                engine = blupigEngine,
                compatibility = { c, r, _, _ -> blupigEngine.compatibility(c, r) },
            ),
        )
        val snapshot = SystemSnapshot(3600, 8000, false, 30.0, 85, true, false, 4)
        return ProAnalysisOrchestrator(
            context = app,
            primary = primary,
            verifiers = slots,
            llmRunner = LlamaCli(app, cli, ModelDownloadManager(app)),
            modelManager = ModelDownloadManager(app),
            settings = ProSettings(app),
            snapshotProvider = { snapshot },
        )
    }

    @Before
    fun setUp() {
        app.getSharedPreferences("paper_gomoku", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_pro", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("paper_gomoku_llm", Context.MODE_PRIVATE).edit().clear().commit()
        ProStore.updateBoard(GameState(15, 15))
        ProStore.result = null
        ProStore.review = null
        ProStore.coach = null
        EngineAssets.installBundledFallback(app)
        EngineAssets.testReadyOverride = true
    }

    @After
    fun tearDown() {
        AnalysisController.resetFactoriesForTest()
        EngineAssets.testReadyOverride = null
    }

    private fun stateWith(stones: List<Triple<Int, Int, Int>>, toMove: Int, cols: Int = 15, rows: Int = 15): GameState {
        val s = GameState(cols, rows)
        for ((x, y, c) in stones) s.place(x, y, c)
        s.toMove = toMove
        return s
    }

    private fun describe(tag: String, r: ProAnalysisResult): String {
        val ops = r.engineOpinions.joinToString(" | ") { op ->
            val active = op.available && op.x != null && op.y != null
            "${op.engineName}:${if (active) op.coord + "/" + op.evalText + "/d" + op.depth + "/n" + op.nodes else "未参与(" + op.note + ")"}"
        }
        return "[M3-REAL-$tag] tier=${r.tier.label} divergence=${r.divergence} note=${r.divergenceNote} " +
            "candidates=" + r.candidates.joinToString(",") { "${it.rank}:${it.coord}(${it.sources.joinToString("+")},${it.evalText},d${it.depth},n${it.nodes})" } +
            " ops=$ops elapsed=${r.elapsedMsTotal}ms response=${r.resourceNote}"
    }

    @Test
    fun realThreeEnginesReturnHonestAgreementAndDivergenceScenarios() = runBlocking {
        assumeTrue(
            "需要 x64 Rapfi / PentaZen15 / Blupig 与 llama-cli",
            envFile("RAPFI_TEST_BINARY") != null && envFile("PENTAZEN15_TEST_BINARY") != null &&
                envFile("BLUPIG_TEST_BINARY") != null && envFile("LLAMA_CLI_TEST_BINARY") != null
        )
        val orchestrator = realOrchestrator(enableAllModels = false)
        val scenarios = listOf(
            "opening" to stateWith(
                listOf(
                    Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.WHITE),
                    Triple(7, 8, GameState.BLACK), Triple(8, 7, GameState.WHITE),
                    Triple(9, 9, GameState.BLACK),
                ), GameState.WHITE,
            ),
            "open_four_both_ends" to stateWith(
                listOf(
                    Triple(6, 7, GameState.BLACK), Triple(7, 7, GameState.BLACK),
                    Triple(8, 7, GameState.BLACK), Triple(9, 7, GameState.BLACK),
                    Triple(7, 8, GameState.WHITE), Triple(8, 8, GameState.WHITE),
                    Triple(9, 8, GameState.WHITE), Triple(8, 9, GameState.WHITE),
                ), GameState.BLACK,
            ),
            "open_three_attack" to stateWith(
                listOf(
                    Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.BLACK),
                    Triple(9, 9, GameState.BLACK), Triple(7, 8, GameState.WHITE),
                    Triple(8, 9, GameState.WHITE), Triple(10, 8, GameState.WHITE),
                ), GameState.BLACK,
            ),
            "diagonal_midgame" to stateWith(
                listOf(
                    Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.BLACK),
                    Triple(9, 7, GameState.BLACK), Triple(6, 8, GameState.BLACK),
                    Triple(8, 7, GameState.WHITE), Triple(8, 9, GameState.WHITE),
                    Triple(9, 9, GameState.WHITE), Triple(7, 9, GameState.WHITE),
                ), GameState.BLACK,
            ),
            "rect_12x18" to stateWith(
                listOf(
                    Triple(5, 8, GameState.BLACK), Triple(6, 8, GameState.WHITE),
                    Triple(6, 9, GameState.BLACK), Triple(5, 9, GameState.WHITE),
                    Triple(7, 7, GameState.BLACK),
                ), GameState.WHITE, cols = 12, rows = 18,
            ),
        )
        val out = StringBuilder()
        var agreement: ProAnalysisResult? = null
        var divergence: ProAnalysisResult? = null
        for ((name, state) in scenarios) {
            val result = orchestrator.analyze(state, AnalysisTier.STANDARD)
            val line = describe(name, result)
            println(line)
            out.appendLine(line)
            assertEquals("必须保留三个引擎槽位（含未参与）", 3, result.engineOpinions.size)
            val rapfi = result.engineOpinions[0]
            assertTrue("Rapfi 必须真实参与并返回坐标", rapfi.available && rapfi.x != null && rapfi.y != null)
            assertTrue("真实评测必须返回耗时", result.elapsedMsTotal > 0)
            assertTrue("真实候选至少含 Rapfi 输出", result.candidates.any { it.fromEngine && it.rank == 1 })
            if (state.cols != 15 || state.rows != 15) {
                val penta = result.engineOpinions.first { it.engineName.contains("PentaZen", ignoreCase = true) }
                assertFalse("矩形棋盘 PentaZen 必须明确未参与", penta.available)
                assertTrue("矩形棋盘 PentaZen 必须说明不兼容原因", penta.note.contains("仅支持 15×15"))
                val blupigOp = result.engineOpinions.first { it.engineName.contains("blupig", ignoreCase = true) }
                assertFalse("矩形棋盘 Blupig 必须明确未参与", blupigOp.available)
            }
            if (result.divergence) divergence = result else agreement = result
        }
        val outFile = (System.getProperty("m3.real.evidence") ?: System.getenv("M3_REAL_EVIDENCE"))
            ?.let { File(it) }
        outFile?.parentFile?.mkdirs()
        outFile?.writeText(out.toString())
        println("M3_REAL_AGREEMENT=${agreement != null} M3_REAL_DIVERGENCE=${divergence != null}")
        assertNotNull("至少应有一个真实多引擎一致场景", agreement)
        assertNotNull("应能观察到真实多引擎分歧场景（当前固定棋局集）", divergence)
        assertTrue("分歧说明不能为空", divergence!!.divergenceNote.isNotBlank())
    }

    @Test
    fun realThreeLocalModelsRunAtExtraHighAndReturnMeasuredOutput() = runBlocking {
        val cli = envFile("LLAMA_CLI_TEST_BINARY")
        val models = envDir("LLM_TEST_MODELS_DIR")
        assumeTrue("需要 RAPFI_TEST_BINARY / PENTAZEN15_TEST_BINARY / BLUPIG_TEST_BINARY / LLAMA_CLI_TEST_BINARY / LLM_TEST_MODELS_DIR",
            envFile("RAPFI_TEST_BINARY") != null && envFile("PENTAZEN15_TEST_BINARY") != null &&
                envFile("BLUPIG_TEST_BINARY") != null && cli != null && models != null)
        assumeTrue("需要三个 GGUF 模型齐全", ModelCatalog.models.all { File(models!!, it.fileName).isFile })
        val orchestrator = realOrchestrator(enableAllModels = true)
        val state = stateWith(
            listOf(
                Triple(7, 7, GameState.BLACK), Triple(8, 8, GameState.WHITE),
                Triple(7, 8, GameState.BLACK), Triple(8, 7, GameState.WHITE),
                Triple(9, 9, GameState.BLACK), Triple(9, 8, GameState.WHITE),
                Triple(10, 7, GameState.BLACK),
            ), GameState.WHITE,
        )
        val started = System.currentTimeMillis()
        val result = orchestrator.analyze(state, AnalysisTier.EXTRA_HIGH)
        val wall = System.currentTimeMillis() - started
        println(describe("extra_high", result))
        assertEquals("必须返回三个本地模型槽位", 3, result.llmOpinions.size)
        val lines = ArrayList<String>()
        result.llmOpinions.forEachIndexed { i, op ->
            val excerpt = op.text.replace('\n', ' ').take(180)
            val line = listOf(
                "model${i + 1}", op.role, op.modelId, op.modelName, op.available.toString(),
                (op.elapsedMs ?: 0).toString(),
                op.tokensPerSec?.let { String.format(Locale.US, "%.2f", it) } ?: "null",
                op.warnings.joinToString(";").ifBlank { "-" },
                op.error ?: "-", excerpt,
            ).joinToString("\t")
            println("[M3-LLM] $line")
            lines.add(line)
            assertTrue("${op.role} 必须真实参与并返回文本", op.available && op.text.isNotBlank())
            assertTrue("${op.role} 必须有真实耗时", (op.elapsedMs ?: 0) > 0)
            assertTrue("${op.role} 必须有真实推理速度", (op.tokensPerSec ?: 0.0) > 0.0)
        }
        val outFile = (System.getProperty("m3.real.evidence") ?: System.getenv("M3_REAL_EVIDENCE"))
            ?.let { File(it) }
        if (outFile != null) {
            outFile.parentFile?.mkdirs()
            outFile.appendText(
                "\n[M3-LLM-EXTRA-HIGH] wall=${wall}ms engine=${result.elapsedMsTotal}ms tier=${result.tier.label} " +
                    "ops=" + result.engineOpinions.joinToString(" | ") { "${it.engineName}:${if (it.available && it.coord != null) it.coord else "未参与"}" } + "\n" +
                    lines.joinToString("\n", postfix = "\n") + "\n"
            )
        }
        println("M3_REAL_LLM_WALL=${wall}ms")
    }
}