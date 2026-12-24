package com.papergomoku

import android.content.Context
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.BlupigEngine
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.EngineException
import com.papergomoku.engine.PentaZenEngine
import com.papergomoku.engine.PentaZenGroup
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.VerifierSlot
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import com.papergomoku.service.BenchmarkStore
import com.papergomoku.service.EngineBenchmarkRunner
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * v2 真实独立引擎集成测试（x64 宿主二进制，通过环境变量指定）：
 *  - PENTAZEN15_TEST_BINARY：PentaZen 15 路真实二进制（20 路开关因上游棋形表仍为 15 路会崩溃，未采用）；
 *  - BLUPIG_TEST_BINARY：blupig-gomoku 真实二进制；
 *  - RAPFI_TEST_BINARY：Rapfi 真实二进制（同时使用内置 fallback 资源）。
 * Android arm64 二进制的交叉编译结果另行由 qemu/交付说明验证；未指定二进制时跳过对应用例。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V2RealEngineIntegrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun bin(env: String, sysProp: String): File? {
        val raw = System.getProperty(sysProp) ?: System.getenv(env) ?: return null
        return File(raw).takeIf { it.isFile && it.canExecute() }
    }

    private fun pz15() = bin("PENTAZEN15_TEST_BINARY", "pentazen15.test.binary")
    private fun blupig() = bin("BLUPIG_TEST_BINARY", "blupig.test.binary")
    private fun rapfi() = bin("RAPFI_TEST_BINARY", "rapfi.test.binary")

    @Before
    fun cleanPrefs() {
        ProSettings(context).clearAll()
    }

    private fun win15State(analyzing: Int): Pair<GameState, List<Move>> {
        val moves = listOf(
            Move(3, 7, GameState.BLACK), Move(10, 0, GameState.WHITE),
            Move(4, 7, GameState.BLACK), Move(11, 0, GameState.WHITE),
            Move(5, 7, GameState.BLACK), Move(10, 1, GameState.WHITE),
            Move(6, 7, GameState.BLACK), Move(11, 1, GameState.WHITE)
        )
        return GameState(15, 15).apply {
            moves.forEach { place(it.x, it.y, it.color) }
            toMove = analyzing
        } to moves
    }

    @Test
    fun pentaZen15RealEngineReturnsTacticalMovesAndRespectsLimits() = runBlocking {
        val b15 = pz15()
        assumeTrue("需要 PENTAZEN15_TEST_BINARY", b15 != null)
        val e15 = PentaZenEngine(context, 15, b15)
        val (state, moves) = win15State(GameState.BLACK)
        val win = e15.analyze(AnalysisRequest(15, 15, moves, GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 700L))
        assertTrue("PentaZen15 成五应返回两端之一，实际 ${win.coord}", (win.x == 2 || win.x == 7) && win.y == 7)
        assertEquals(GameState.BLACK, win.color)
        assertNotNull("PentaZen 应输出真实节点数", win.nodes)
        assertTrue(win.nodes!! > 0)
        assertNotNull("PentaZen 应输出真实深度", win.depth)

        val blockMoves = moves.take(7) // 黑 4 白 3，轮到白
        val block = e15.analyze(AnalysisRequest(15, 15, blockMoves, GameState.WHITE, Strength.STRONGEST, timeBudgetMs = 700L))
        assertTrue("PentaZen15 白方封堵应返回 (2,7) 或 (7,7)，实际 ${block.coord}", (block.x == 2 || block.x == 7) && block.y == 7)
        assertEquals(GameState.WHITE, block.color)

        val empty = e15.analyze(AnalysisRequest(15, 15, emptyList(), GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 500L))
        assertTrue("15 路空盘应返回合法空位", empty.x in 0 until 15 && empty.y in 0 until 15)

        // 兼容性限制：非交替局面 / 矩形 / 其他尺寸均明确拒绝
        assertFalse(e15.compatibility(15, 15, listOf(Move(3, 3, GameState.BLACK), Move(4, 4, GameState.BLACK)), GameState.BLACK).first)
        assertFalse(e15.compatibility(15, 18, emptyList(), GameState.BLACK).first)
        assertFalse(e15.compatibility(12, 12, emptyList(), GameState.BLACK).first)

        val group = PentaZenGroup(context, b15)
        assertTrue(group.compatibility(15, 15, moves, GameState.BLACK).first)
        assertFalse("PentaZen 20×20 不得伪称兼容", group.compatibility(20, 20, emptyList(), GameState.BLACK).first)
        assertTrue(group.compatibility(20, 20, emptyList(), GameState.BLACK).second.contains("20×20"))
    }

    @Test
    fun blupigRealEngineSupports15to20SquareAndAnalyzingColorFlag() = runBlocking {
        val bin = blupig()
        assumeTrue("需要 BLUPIG_TEST_BINARY", bin != null)
        val workDir = File(context.cacheDir, "blupig-test").apply { mkdirs() }
        val engine = BlupigEngine(context, binaryOverride = bin, workDirOverride = workDir)

        val empty15 = engine.analyze(AnalysisRequest(15, 15, emptyList(), GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 900L))
        assertEquals(7, empty15.x); assertEquals(7, empty15.y)
        assertNotNull("空盘 BEGIN 路径没有搜索指标属于协议事实，不应伪造", empty15.rawInfo)
        val empty20 = engine.analyze(AnalysisRequest(20, 20, emptyList(), GameState.WHITE, Strength.STRONGEST, timeBudgetMs = 900L))
        assertTrue("20 路空盘应返回合法空位", empty20.x in 0 until 20 && empty20.y in 0 until 20)

        val (state, moves) = win15State(GameState.BLACK)
        val win = engine.analyze(AnalysisRequest(15, 15, moves, GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 900L))
        assertTrue("blupig 黑方成五应返回两端之一，实际 ${win.coord}", (win.x == 2 || win.x == 7) && win.y == 7)
        assertNotNull("非空 BOARD 路径应输出真实 node_cnt", win.nodes)

        val blockMoves = moves.take(7) // 分析白方（flag=1），黑方四连为对手（flag=2）
        val block = engine.analyze(AnalysisRequest(15, 15, blockMoves, GameState.WHITE, Strength.STRONGEST, timeBudgetMs = 900L))
        assertTrue("blupig 把分析方映射为 flag=1 后应封堵黑四，实际 ${block.coord}", (block.x == 2 || block.x == 7) && block.y == 7)
        assertEquals(GameState.WHITE, block.color)

        val moves20 = listOf(
            Move(8, 10, GameState.BLACK), Move(0, 0, GameState.WHITE),
            Move(9, 10, GameState.BLACK), Move(1, 0, GameState.WHITE),
            Move(10, 10, GameState.BLACK), Move(0, 1, GameState.WHITE),
            Move(11, 10, GameState.BLACK), Move(1, 1, GameState.WHITE)
        )
        val win20 = engine.analyze(AnalysisRequest(20, 20, moves20, GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 900L))
        assertTrue("blupig 20 路成五应返回 (7,10)/(12,10)，实际 ${win20.coord}", (win20.x == 7 || win20.x == 12) && win20.y == 10)

        assertFalse(engine.compatibility(12, 18).first)
        assertFalse(engine.compatibility(14, 14).first)
        assertTrue(engine.compatibility(16, 16).first)
        var rejected = false
        try {
            engine.analyze(AnalysisRequest(12, 18, emptyList(), GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 500L))
        } catch (e: EngineException) {
            rejected = true
        }
        assertTrue("矩形应被 blupig 明确拒绝", rejected)
    }

    @Test
    fun realEngineBenchmarkRunsFixedCasesAndSelfPlayAndPersists() = runBlocking {
        val rb = rapfi()
        val pb = pz15()
        val bb = blupig()
        assumeTrue("需要 RAPFI_TEST_BINARY / PENTAZEN15_TEST_BINARY / BLUPIG_TEST_BINARY", rb != null && pb != null && bb != null)
        EngineAssets.installBundledFallback(context)
        val runner = EngineBenchmarkRunner(
            context = context,
            rapfiBinaryOverride = rb,
            rapfiEngineDirOverride = EngineAssets.engineDir(context),
            pentazenBinaryOverride = pb,
            blupigBinaryOverride = bb
        )
        val records = runner.run { msg -> println("V2_BENCH_PROGRESS $msg") }
        for (r in records) {
            println("V2_BENCH_REC ${r.engineId} ${r.boardSize} fixed=${r.passed}/${r.total} self=${r.wins}/${r.losses}/${r.draws}(${r.selfPlayGames}) note=${r.note}")
        }
        val rapfiFixed = records.filter { it.engineId == ProAnalysisOrchestrator.RAPFI_ID && it.total > 0 }
        assertTrue("Rapfi 固定局面应有通过记录", rapfiFixed.isNotEmpty() && rapfiFixed.sumOf { it.passed } > 0)
        val pzRows = records.filter { it.engineId == ProAnalysisOrchestrator.PENTAZEN_ID }
        assertTrue("PentaZen 应参与 15×15 自对弈", pzRows.any { it.selfPlayGames > 0 })
        assertTrue("PentaZen 不应被错误用于 20×20 自对弈", pzRows.none { it.boardSize.startsWith("20") })
        val selfRows = records.filter { it.selfPlayGames > 0 }
        val totalGames = selfRows.sumOf { it.selfPlayGames } / 2
        assertEquals("15×15 三对 + 20×20 一对，交换先后手共 8 局自对弈", 8, totalGames)
        assertTrue("自对弈不应出现非法落点或引擎异常", selfRows.none { it.note.contains("引擎异常") || it.note.contains("非法落点") || it.note.contains("不兼容") })
        assertTrue("自对弈记录应有真实胜负或截断和棋", selfRows.all { it.wins + it.losses + it.draws == it.selfPlayGames })
        val storeSettings = ProSettings(context)
        BenchmarkStore.save(storeSettings, records)
        val loaded = BenchmarkStore.load(storeSettings)
        assertEquals(records.size, loaded.size)
        val sample = loaded.first { it.selfPlayGames > 0 }
        assertEquals(records.first { it.engineId == sample.engineId && it.boardSize == sample.boardSize }.wins, sample.wins)
    }

    @Test
    fun realThreeEngineOrchestratorWorksOn15x15AndAdaptsRectangularAnd20x20() = runBlocking {
        val b15 = pz15()
        val bb = blupig()
        val rb = rapfi()
        assumeTrue("需要 PENTAZEN15、BLUPIG、RAPFI 测试二进制", b15 != null && bb != null && rb != null)
        EngineAssets.installBundledFallback(context)
        assertTrue(EngineAssets.hasValidAssets(context))

        val workDir = File(context.cacheDir, "blupig-orch").apply { mkdirs() }
        val rapfiEngine = RapfiEngine(context, binaryOverride = rb)
        val pzGroup = PentaZenGroup(context, b15)
        val blupigEngine = BlupigEngine(context, binaryOverride = bb, workDirOverride = workDir)
        val slots = listOf(
            VerifierSlot(ProAnalysisOrchestrator.PENTAZEN_ID, "PentaZen", "0.4.18", "独立验证引擎", pzGroup) { c, r, s, a -> pzGroup.compatibility(c, r, s, a) },
            VerifierSlot(ProAnalysisOrchestrator.BLUPIG_ID, "blupig-gomoku", "gomoku-git", "补充分析引擎", blupigEngine) { c, r, _, _ -> blupigEngine.compatibility(c, r) }
        )
        val settings = ProSettings(context).apply { autoResourceMode = true }
        val orch = ProAnalysisOrchestrator(
            context, rapfiEngine, slots,
            modelManager = ModelDownloadManager(context), settings = settings,
            snapshotProvider = { SystemSnapshot(4096, 8192, false, 30.0, 90, true, false, 8) }
        )

        // ---- 15×15：三引擎均兼容并真实参与；黑方有四连 ----
        val (state15, moves15) = win15State(GameState.BLACK)
        val r15 = orch.analyze(state15, AnalysisTier.STANDARD)
        val rapfiOp = r15.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.RAPFI_ID }
        val pzOp = r15.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.PENTAZEN_ID }
        val bpOp = r15.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.BLUPIG_ID }
        assertTrue("Rapfi 15×15 应可用：${rapfiOp.note}", rapfiOp.available && rapfiOp.coord != null)
        assertTrue("PentaZen 15×15 应兼容且可用：${pzOp.note}", pzOp.compatible && pzOp.available && pzOp.coord != null)
        assertTrue("blupig 15×15 应兼容且可用：${bpOp.note}", bpOp.compatible && bpOp.available && bpOp.coord != null)
        assertTrue((pzOp.nodes ?: 0) > 0)
        assertTrue((pzOp.depth ?: 0) > 0)
        println("V2_REAL_15 tier=STANDARD elapsed=${r15.elapsedMsTotal}ms rapfi=${rapfiOp.coord}(eval=${rapfiOp.evalText},d=${rapfiOp.depth},n=${rapfiOp.nodes},sp=${rapfiOp.speed}) pz=${pzOp.coord}(d=${pzOp.depth},n=${pzOp.nodes},sp=${pzOp.speed}) blupig=${bpOp.coord}(d=${bpOp.depth},n=${bpOp.nodes}) candidates=${r15.candidates.map { "${it.rank}:${it.coord}[${it.sources}]" }}")
        // 立即成五局面下 Rapfi 直接给出落点、不输出搜索指标：此时必须保持 null 而不是伪造成 0；
        // 再用一个普通开局局面验证 Rapfi 真实 MESSAGE 指标解析。
        assertTrue("立即成五时 Rapfi 无评分应保持 null", rapfiOp.evalScore == null)
        val openRec = rapfiEngine.analyze(AnalysisRequest(15, 15, listOf(Move(7, 7, GameState.BLACK), Move(8, 8, GameState.WHITE)), GameState.BLACK, Strength.STRONGEST, timeBudgetMs = 900L))
        assertNotNull("普通局面 Rapfi 应输出真实深度", openRec.depth)
        assertTrue("普通局面 Rapfi 应输出真实节点", (openRec.nodes ?: 0) > 0)
        assertNotNull("普通局面 Rapfi 应输出真实评分", openRec.evalScore)
        println("V2_REAL_RAPFI_OPEN coord=${openRec.coord} eval=${openRec.evalText} d=${openRec.depth} n=${openRec.nodes} sp=${openRec.speed} ms=${openRec.elapsedMs}")
        assertTrue(r15.candidates.isNotEmpty())
        assertTrue(r15.candidates.all { it.x in 0 until 15 && it.y in 0 until 15 && state15.stoneAt(it.x, it.y) == GameState.EMPTY })
        assertEquals("候选坐标不得重复", r15.candidates.size, r15.candidates.map { it.x to it.y }.distinct().size)
        assertNull("立即成五且 Rapfi 未返回评分时不得编造胜率", r15.winRate)
        val openState = GameState(15, 15).apply {
            place(7, 7, GameState.BLACK)
            place(8, 8, GameState.WHITE)
            toMove = GameState.BLACK
        }
        val openResult = orch.analyze(openState, AnalysisTier.INSTANT)
        assertNotNull("普通开局有真实评分时应给出未校准胜率区间", openResult.winRate)
        assertFalse("未完成自对弈校准前必须标记未校准", openResult.winRate!!.calibrated)
        assertTrue(openResult.winRate!!.confidence.contains("未校准"))

        // ---- 12×18 矩形：Rapfi 承载精确分析并给出唯一成五点；PentaZen/blupig 明确不兼容 ----
        val rectMoves = listOf(
            Move(8, 17, GameState.BLACK), Move(0, 0, GameState.WHITE),
            Move(9, 17, GameState.BLACK), Move(1, 0, GameState.WHITE),
            Move(10, 17, GameState.BLACK), Move(0, 1, GameState.WHITE),
            Move(11, 17, GameState.BLACK), Move(1, 1, GameState.WHITE)
        )
        val stateRect = GameState(12, 18).apply {
            rectMoves.forEach { place(it.x, it.y, it.color) }
            toMove = GameState.BLACK
        }
        val rRect = orch.analyze(stateRect, AnalysisTier.INSTANT)
        val rapfiRect = rRect.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.RAPFI_ID }
        assertEquals("H18", rapfiRect.coord) // x=7,y=17 -> H18
        val pzRect = rRect.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.PENTAZEN_ID }
        val bpRect = rRect.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.BLUPIG_ID }
        assertFalse(pzRect.compatible)
        assertTrue(pzRect.note.contains("12×18"))
        assertFalse(bpRect.compatible)
        assertTrue(bpRect.note.contains("12×18"))
        assertTrue(rRect.candidates.all { it.x in 0 until 12 && it.y in 0 until 18 })
        assertTrue(rRect.divergenceNote.contains("只有主力引擎"))
        println("V2_REAL_RECT 12x18 elapsed=${rRect.elapsedMsTotal}ms rapfi=${rapfiRect.coord} candidates=${rRect.candidates.map { it.coord }}")

        // ---- 20×20：Rapfi 与 blupig 兼容并真实参与；PentaZen 明确不兼容（仅 15×15） ----
        val moves20 = listOf(
            Move(8, 10, GameState.BLACK), Move(0, 0, GameState.WHITE),
            Move(9, 10, GameState.BLACK), Move(1, 0, GameState.WHITE),
            Move(10, 10, GameState.BLACK), Move(0, 1, GameState.WHITE),
            Move(11, 10, GameState.BLACK), Move(1, 1, GameState.WHITE)
        )
        val state20 = GameState(20, 20).apply {
            moves20.forEach { place(it.x, it.y, it.color) }
            toMove = GameState.BLACK
        }
        val r20 = orch.analyze(state20, AnalysisTier.STANDARD)
        val pz20Op = r20.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.PENTAZEN_ID }
        val bp20Op = r20.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.BLUPIG_ID }
        val rapfi20Op = r20.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.RAPFI_ID }
        assertTrue("Rapfi 20×20 应可用：${rapfi20Op.note}", rapfi20Op.available && rapfi20Op.coord != null)
        assertFalse("PentaZen 20×20 应明确不兼容", pz20Op.compatible)
        assertTrue(pz20Op.note.contains("20×20"))
        assertTrue("blupig 20×20 应兼容且可用：${bp20Op.note}", bp20Op.compatible && bp20Op.available && bp20Op.coord != null)
        assertTrue("20 路成五首选应为 (7,10) 或 (12,10) 附近合法点；实际 rapfi=${rapfi20Op.coord} blupig=${bp20Op.coord}",
            listOf(rapfi20Op.coord, bp20Op.coord).all { it == "H11" || it == "M11" })
        assertTrue(r20.candidates.all { it.x in 0 until 20 && it.y in 0 until 20 })
        println("V2_REAL_20 tier=STANDARD elapsed=${r20.elapsedMsTotal}ms rapfi=${rapfi20Op.coord} pzCompatible=${pz20Op.compatible} blupig=${bp20Op.coord}(d=${bp20Op.depth},n=${bp20Op.nodes})")
    }
}