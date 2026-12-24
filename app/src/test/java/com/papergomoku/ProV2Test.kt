package com.papergomoku

import android.content.Context
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.Recommendation
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LlmGuard
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmStage
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.ThreatKind
import com.papergomoku.model.WinRateEstimator
import com.papergomoku.service.BenchmarkStore
import com.papergomoku.service.CoachService
import com.papergomoku.service.EngineTestRecord
import com.papergomoku.service.LlmBenchmarkStore
import com.papergomoku.service.LlmTestRecord
import com.papergomoku.service.MoveEvaluator
import com.papergomoku.service.ReviewService
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * v2 核心逻辑测试：威胁识别、档位预算、LLM 数据约束、未校准胜率、编排器候选生成、
 * 历史局面重建单步评价、整盘复盘、教练回退、设置与基准存储。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProV2Test {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private class ScriptEngine(private val plan: (AnalysisRequest) -> Recommendation) : GomokuEngine {
        val requests = mutableListOf<AnalysisRequest>()
        override suspend fun analyze(
            request: AnalysisRequest,
            onProgress: (completed: Int, total: Int) -> Unit
        ): Recommendation {
            requests.add(request)
            onProgress(0, 1)
            onProgress(1, 1)
            return plan(request)
        }
    }

    private fun rec(x: Int, y: Int, color: Int = GameState.BLACK, eval: Double? = 120.0, text: String? = "120", depth: Int = 12, nodes: Long = 12345L) =
        Recommendation(x, y, color, Strength.STRONGEST, 42L, text, 1, false, evalScore = eval, depth = depth, nodes = nodes, speed = 678L)

    @Before
    fun cleanPrefs() {
        ProSettings(context).clearAll()
    }

    // ---------------- 威胁识别 ----------------

    @Test
    fun threatDetectorFindsImmediateWinAndMustBlock() {
        val stones = listOf(
            Move(3, 7, GameState.BLACK), Move(4, 7, GameState.BLACK), Move(5, 7, GameState.BLACK), Move(6, 7, GameState.BLACK),
            Move(0, 0, GameState.WHITE), Move(12, 12, GameState.WHITE)
        )
        val tacBlack = ThreatDetector.analyze(15, 15, stones, GameState.BLACK)
        assertEquals(setOf(2 to 7, 7 to 7), tacBlack.side(GameState.BLACK).immediateWinPoints.toSet())
        assertTrue(tacBlack.side(GameState.BLACK).threats.any { it.kind == ThreatKind.OPEN_FOUR || it.kind == ThreatKind.FOUR || it.kind == ThreatKind.FIVE })
        assertTrue(tacBlack.mustBlock.isEmpty())

        val tacWhiteToMove = ThreatDetector.analyze(15, 15, stones, GameState.WHITE)
        assertEquals(setOf(2 to 7, 7 to 7), tacWhiteToMove.mustBlock.toSet())
        assertTrue(tacWhiteToMove.side(GameState.WHITE).immediateWinPoints.isEmpty())
        assertTrue(ThreatDetector.isWinningMove(15, 15, stones, 2, 7, GameState.BLACK))
        assertFalse(ThreatDetector.isWinningMove(15, 15, stones, 1, 7, GameState.BLACK))
    }

    @Test
    fun threatDetectorOpenFourAndPlacementClassification() {
        val base = listOf(
            Move(4, 7, GameState.BLACK), Move(5, 7, GameState.BLACK), Move(6, 7, GameState.BLACK),
            Move(0, 0, GameState.WHITE), Move(0, 1, GameState.WHITE)
        )
        val info = ThreatDetector.classifyPlacement(15, 15, base, 7, 7, GameState.BLACK)
        assertEquals(ThreatKind.OPEN_FOUR, info.kind)
        val tac = ThreatDetector.analyze(15, 15, base, GameState.BLACK)
        assertTrue(tac.side(GameState.BLACK).openFourCreationPoints.contains(3 to 7) || tac.side(GameState.BLACK).openFourCreationPoints.contains(7 to 7))
    }

    // ---------------- 档位与预算 ----------------

    @Test
    fun analysisTiersHaveRealIncreasingBudgetsAndLlmStages() {
        val all = AnalysisTier.entries
        assertEquals(5, all.size)
        assertEquals(listOf("低", "中", "高", "极高", "Ultra Max"), all.map { it.label })
        for (i in 1 until all.size) {
            assertTrue("主力预算应随档位提高", all[i].rapfiPrimaryMs > all[i - 1].rapfiPrimaryMs)
            assertTrue("最大深度应随档位提高", all[i].maxDepth > all[i - 1].maxDepth)
        }
        assertEquals(LlmStage.NONE, AnalysisTier.INSTANT.llmStage)
        assertEquals(LlmStage.NONE, AnalysisTier.STANDARD.llmStage)
        assertEquals(LlmStage.PRIMARY_ONLY, AnalysisTier.HIGH.llmStage)
        assertEquals(LlmStage.ALL, AnalysisTier.EXTRA_HIGH.llmStage)
        assertEquals(LlmStage.ALL, AnalysisTier.ULTRA_MAX.llmStage)
        assertFalse(AnalysisTier.INSTANT.useSecondEngine)
        assertTrue(AnalysisTier.STANDARD.useSecondEngine)
        assertTrue(AnalysisTier.HIGH.extraValidation)
        assertEquals(AnalysisTier.STANDARD, AnalysisTier.fromName("UNKNOWN"))
    }

    // ---------------- LLM 数据约束 ----------------

    @Test
    fun llmGuardFiltersUnverifiedCoordsPercentAndMetrics() {
        val raw = "\u001B[32m<think>隐藏推理</think><|im_end|>\n推荐 H8，另一手 N1 也可；对手胜率 73%，我方 61%；搜索节点 999999，深度 88。H8 是白名单。<|end|>"
        val res = LlmGuard.sanitize(
            raw,
            allowedCoords = setOf("H8"),
            allowedPercents = setOf(61),
            allowedMetricValues = setOf("12345")
        )
        assertFalse(res.text.contains("\u001B"))
        assertFalse(res.text.contains("<think>"))
        assertFalse(res.text.contains("隐藏推理"))
        assertTrue(res.text.contains("H8"))
        assertTrue(res.text.contains("61%"))
        assertFalse(res.text.contains("73%"))
        assertTrue(res.text.contains("【未验证百分比】"))
        assertTrue(res.text.contains("【未验证数值】"))
        // N1 在非坐标词白名单内，不被替换；但也可作为未验证坐标 —— 这里仅要求 73%/999999/深度 88 被处理
        assertTrue(res.warnings.any { it.contains("百分比") })
        assertTrue(res.warnings.any { it.contains("指标") })
        val coordRes = LlmGuard.sanitize("推荐 Z9，另一手 A1", setOf("H8"), emptySet())
        assertFalse(coordRes.text.contains("Z9"))
        assertFalse(coordRes.text.contains("A1"))
        assertTrue(coordRes.text.contains("【未验证坐标】"))
        assertTrue(coordRes.warnings.any { it.contains("坐标") })
        // 引擎的将杀/分值记号（+M19、+v3）不是棋盘坐标，不能被误替换
        val mateRes = LlmGuard.sanitize("首选 H7，评分 +M19，验证 +v3", setOf("H7"), emptySet())
        assertTrue(mateRes.text.contains("+M19"))
        assertTrue(mateRes.text.contains("+v3"))
        assertFalse(mateRes.text.contains("【未验证坐标】"))
        // 中文坐标表述同样必须接受白名单校验，不能绕过坐标约束
        val cnRes = LlmGuard.sanitize("首选第8列第8行；第15列第15行有误", setOf("H8"), emptySet())
        assertTrue(cnRes.text.contains("H8"))
        assertFalse(cnRes.text.contains("第15列第15行"))
        assertTrue(cnRes.text.contains("【未验证坐标】"))
        assertTrue(cnRes.warnings.any { it.contains("坐标") })
    }

    // ---------------- 胜率 ----------------

    @Test
    fun winRateIsNullWithoutEvalAndAlwaysUncalibratedWithRealEval() {
        assertNull(WinRateEstimator.estimate(null, GameState.BLACK, null))
        val w = WinRateEstimator.estimate(350.0, GameState.BLACK, null)
        assertNotNull(w)
        assertFalse(w!!.calibrated)
        assertTrue(w.confidence.contains("低"))
        assertTrue(w.blackLow in 2..96 && w.blackHigh in 4..98)
        assertTrue(w.whiteLow < w.whiteHigh)
        assertEquals(100 - w.blackHigh, w.whiteLow)
        val negative = WinRateEstimator.estimate(-350.0, GameState.BLACK, null)!!
        assertTrue(negative.blackHigh < 50)
    }

    // ---------------- 编排器（假引擎） ----------------

    @Test
    fun orchestratorBuildsThreeEngineCandidatesWithBannedAlternativesAndNoLlmWhenModelsMissing() = runBlocking {
        val settings = ProSettings(context).apply { autoResourceMode = true }
        val primary = ScriptEngine { req ->
            when (req.banned.size) {
                0 -> rec(7, 7, eval = 220.0, text = "220", depth = 21, nodes = 45678L)
                1 -> rec(6, 6, eval = 100.0, text = "100", depth = 18, nodes = 23456L)
                else -> rec(8, 8, eval = 50.0, text = "50", depth = 16, nodes = 12345L)
            }
        }
        val verifierA = ScriptEngine { rec(7, 7, color = GameState.BLACK, eval = null, text = null, depth = 15, nodes = 8888L) }
        val verifierB = ScriptEngine { rec(8, 8, color = GameState.BLACK, eval = null, text = null, depth = 9, nodes = 777L) }
        val slots = listOf(
            com.papergomoku.engine.VerifierSlot("p", "P", "1", "验证", verifierA) { _, _, _, _ -> true to "ok" },
            com.papergomoku.engine.VerifierSlot("b", "B", "1", "补充", verifierB) { _, _, _, _ -> true to "ok" }
        )
        val orch = ProAnalysisOrchestrator(
            context, primary, slots,
            llmRunner = LlamaCli(context),
            modelManager = ModelDownloadManager(context),
            settings = settings,
            snapshotProvider = { SystemSnapshot(2048, 4096, false, 30.0, 80, false, false, 8) }
        )
        val state = GameState(15, 15)
        val progress = mutableListOf<String>()
        val result = orch.analyze(state, AnalysisTier.STANDARD, onProgress = { progress.add(it.stage) })

        assertEquals(3, primary.requests.size)
        assertEquals(emptyList<Pair<Int, Int>>(), primary.requests[0].banned)
        assertEquals(listOf(7 to 7), primary.requests[1].banned)
        assertEquals(listOf(7 to 7, 6 to 6), primary.requests[2].banned)
        assertEquals(1, verifierA.requests.size)
        assertEquals(1, verifierB.requests.size)
        assertEquals(3, result.candidates.size)
        assertEquals(listOf("H8", "G7", "I9"), result.candidates.sortedBy { it.rank }.map { it.coord })
        assertTrue(result.candidates.all { it.fromEngine })
        assertEquals(3, result.engineOpinions.size)
        assertTrue(result.engineOpinions.all { it.available && it.coord != null })
        assertEquals(45678L, result.engineOpinions.first { it.engineId == ProAnalysisOrchestrator.RAPFI_ID }.nodes)
        assertTrue(result.divergenceNote.contains("分歧"))
        assertTrue(result.verificationNotes.any { it.contains("额外深搜复核") })
        assertTrue("Standard 档位不应有可用语言模型输出", result.llmOpinions.none { it.available })
        assertTrue(result.llmOpinions.isNotEmpty() && result.llmOpinions.all { !it.error.isNullOrBlank() })
        assertNotNull(result.winRate)
        assertFalse(result.winRate!!.calibrated)
        assertTrue(result.elapsedMsTotal >= 0)
        assertTrue(progress.isNotEmpty())
        assertFalse(result.partial)
        assertFalse(result.cancelled)
    }

    @Test
    fun orchestratorSkipsIncompatibleVerifierAndMarksNotes() = runBlocking {
        val settings = ProSettings(context).apply { autoResourceMode = true }
        val primary = ScriptEngine { req -> if (req.banned.isEmpty()) rec(5, 5) else rec(6, 5) }
        val incompatible = ScriptEngine { throw AssertionError("不兼容引擎不应被调用") }
        val slots = listOf(
            com.papergomoku.engine.VerifierSlot("pz", "PentaZen", "0.4.18", "验证", incompatible) { c, r, _, _ -> false to "仅支持 15×15 正方形（当前 ${c}×${r}）" }
        )
        val orch = ProAnalysisOrchestrator(
            context, primary, slots,
            modelManager = ModelDownloadManager(context), settings = settings,
            snapshotProvider = { SystemSnapshot(2048, 4096, false, 30.0, 80, false, false, 8) }
        )
        val result = orch.analyze(GameState(12, 18), AnalysisTier.STANDARD)
        assertTrue("不兼容验证引擎不应被调用", incompatible.requests.isEmpty())
        assertTrue(result.engineOpinions.any { it.engineId == "pz" && !it.compatible && it.note.contains("12×18") })
        assertTrue(result.divergenceNote.contains("只有主力引擎"))
        assertTrue(result.candidates.isNotEmpty())
        assertTrue(result.candidates.all { it.x in 0 until 12 && it.y in 0 until 18 })
    }

    @Test
    fun ultraPartialCallbacksAndStopPreservePartial() = runBlocking {
        val settings = ProSettings(context).apply { autoResourceMode = true }
        val primary = ScriptEngine { req -> when (req.banned.size) { 0 -> rec(7, 7); 1 -> rec(6, 6); else -> rec(8, 8) } }
        val orch = ProAnalysisOrchestrator(
            context, primary, emptyList(), modelManager = ModelDownloadManager(context), settings = settings,
            snapshotProvider = { SystemSnapshot(2048, 4096, false, 30.0, 80, false, false, 8) }
        )
        val partials = mutableListOf<Boolean>()
        val result = orch.analyze(GameState(15, 15), AnalysisTier.ULTRA_MAX, onPartial = { partials.add(it.partial) })
        // Instant/Standard 预算的假引擎会很快完成；Ultra 的两轮持续深搜仍应触发 partial 回调，最终 partial=false
        assertTrue(partials.isNotEmpty())
        assertTrue(partials.any { it })
        assertFalse(result.partial)
        assertTrue(result.tier == AnalysisTier.ULTRA_MAX)
    }

    // ---------------- 历史重建单步评价 / 复盘 ----------------

    @Test
    fun moveEvaluatorRebuildsPositionBeforeMoveAndDetectsMissedWinAndMissedBlock() = runBlocking {
        // 第 7 手（索引 6）黑棋补成四连后，第 9 手（索引 8）黑棋没有成五 → 错失胜机
        val history = listOf(
            Move(3, 7, GameState.BLACK), Move(10, 0, GameState.WHITE),
            Move(4, 7, GameState.BLACK), Move(11, 0, GameState.WHITE),
            Move(5, 7, GameState.BLACK), Move(10, 1, GameState.WHITE),
            Move(6, 7, GameState.BLACK), Move(11, 1, GameState.WHITE),
            Move(9, 9, GameState.BLACK)
        )
        val fake = ScriptEngine { req -> rec(2, 7, color = req.analyzingColor) }
        val evaluator = MoveEvaluator(fake, engineReady = true)
        val missedWin = evaluator.evaluate(15, 15, history, 8, budgetMs = 200)
        assertEquals("错失胜机", missedWin.grade)
        assertTrue(missedWin.summary.contains("B8") || missedWin.summary.contains("C8") || missedWin.summary.contains("H8"))
        // 关键：评价第 9 手时发给引擎的是前 8 手，而不是最终 9 手
        assertEquals(1, fake.requests.size)
        assertEquals(8, fake.requests[0].stones.size)
        assertFalse(fake.requests[0].stones.any { it.x == 9 && it.y == 9 })
        assertEquals(GameState.BLACK, fake.requests[0].analyzingColor)
        assertEquals(200L, fake.requests[0].timeBudgetMs)

        // 白棋第 8 手（索引 7）没有封堵黑棋四连两端 → 严重失误
        val fake2 = ScriptEngine { req -> rec(2, 7, color = req.analyzingColor) }
        val missedBlock = MoveEvaluator(fake2, engineReady = true).evaluate(15, 15, history, 7, budgetMs = 150)
        assertEquals("严重失误", missedBlock.grade)
        assertEquals(7, fake2.requests[0].stones.size)
        assertEquals(GameState.WHITE, fake2.requests[0].analyzingColor)

        // 正确封堵 → 至少好棋；无引擎时明确标注未参与
        val blockHistory = history.dropLast(1).toMutableList().apply { set(7, Move(7, 7, GameState.WHITE)) }
        val blockFake = ScriptEngine { req -> rec(7, 7, color = req.analyzingColor) }
        val good = MoveEvaluator(blockFake, true).evaluate(15, 15, blockHistory, 7)
        assertTrue("正确封堵应评价为好棋/优秀，实际 ${good.grade}", good.grade.startsWith("优秀") || good.grade.startsWith("好棋"))
        val noEngine = MoveEvaluator(null, false).evaluate(15, 15, blockHistory, 7)
        assertTrue(noEngine.note.contains("引擎未参与"))
    }

    @Test
    fun reviewServiceEvaluatesEveryMoveAndRebuildsHistory() = runBlocking {
        val history = listOf(
            Move(3, 7, GameState.BLACK), Move(10, 0, GameState.WHITE),
            Move(4, 7, GameState.BLACK), Move(11, 0, GameState.WHITE),
            Move(5, 7, GameState.BLACK), Move(10, 1, GameState.WHITE),
            Move(6, 7, GameState.BLACK), Move(11, 1, GameState.WHITE),
            Move(9, 9, GameState.BLACK)
        )
        val state = GameState(15, 15)
        history.forEach { state.place(it.x, it.y, it.color) }
        val fake = ScriptEngine { req -> rec(2, 7, color = req.analyzingColor) }
        val service = ReviewService(MoveEvaluator(fake, true))
        val progress = mutableListOf<Int>()
        val report = service.generate(state, onProgress = { cur, _, _ -> progress.add(cur) }, allowLlm = false)
        assertEquals(9, report.totalMoves)
        assertEquals(9, report.moves.size)
        assertTrue(report.engineUsed)
        assertTrue(report.missedWins.any { it.index == 8 && it.grade == "错失胜机" })
        assertTrue(report.keyMistakes.any { it.index == 7 && it.grade == "严重失误" })
        assertTrue(report.overall.contains("重建当时局面"))
        assertTrue(report.opponentAssessment.contains("不能据此断言对手是否使用 AI"))
        assertTrue(report.blackSummary.contains("黑棋"))
        assertTrue(report.whiteSummary.contains("白棋"))
        assertNotNull(report.accuracyBlack)
        assertNotNull(report.accuracyWhite)
        // 所有发给引擎的重建局面都不包含“完整最终 9 手的棋盘”，且请求棋子数随手数递增
        val counts = fake.requests.map { it.stones.size }
        assertTrue(counts.isNotEmpty())
        assertTrue(counts.all { it < history.size })
        assertTrue(fake.requests.none { req -> req.stones.size == history.size })
        // 进度最后一次为 9/9
        assertEquals(9, progress.last())
        assertNull(report.llmNarrative)
    }

    // ---------------- 教练回退 ----------------

    @Test
    fun coachFallsBackToDeterministicTemplateWhenModelsMissing() = runBlocking {
        val settings = ProSettings(context).apply { autoResourceMode = true }
        val primary = ScriptEngine { req -> if (req.banned.isEmpty()) rec(7, 7, eval = 180.0, text = "180") else rec(6, 6) }
        val orch = ProAnalysisOrchestrator(
            context, primary, emptyList(), modelManager = ModelDownloadManager(context), settings = settings,
            snapshotProvider = { SystemSnapshot(2048, 4096, false, 30.0, 80, false, false, 8) }
        )
        val state = GameState(15, 15)
        val result = orch.analyze(state, AnalysisTier.STANDARD)
        val coach = CoachService(
            LlamaCli(context), ModelDownloadManager(context), settings,
            { SystemSnapshot(2048, 4096, false, 30.0, 80, false, false, 8) }
        ).generate(state, result)
        assertTrue(coach.generatedBy.contains("规则化") || coach.generatedBy.contains("确定性"))
        assertTrue(coach.text.contains("H8"))
        assertFalse(coach.text.contains("对手胜率 73%"))
        assertTrue(coach.text.contains("威胁"))
    }

    // ---------------- 设置与基准存储 ----------------

    @Test
    fun settingsDefaultsAndManualToggles() {
        val s = ProSettings(context)
        assertTrue(s.autoResourceMode)
        assertEquals(AnalysisTier.STANDARD, s.tier)
        assertFalse(s.proMode)
        assertTrue(s.isVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID))
        assertTrue(s.isModelEnabled("any"))
        s.autoResourceMode = false
        s.setVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID, false)
        s.setModelEnabled("m", false)
        assertFalse(s.isVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID))
        assertFalse(s.isModelEnabled("m"))
        s.autoResourceMode = true
        assertTrue("自动模式忽略手动停用", s.isVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID))
        assertTrue(s.autoResourceMode && s.isModelEnabled("m"))
        s.tier = AnalysisTier.ULTRA_MAX
        assertEquals(AnalysisTier.ULTRA_MAX, ProSettings(context).tier)
    }

    @Test
    fun benchmarkStoreRoundTripsRecords() {
        val s = ProSettings(context)
        val records = listOf(
            EngineTestRecord("rapfi", "Rapfi", "0.44.01", "15×15", 2, 3, 480L, "好", 123456L),
            EngineTestRecord("blupig", "blupig", "git", "20×20", 0, 2, 650L, "失败", 123456L)
        )
        BenchmarkStore.save(s, records)
        val loaded = BenchmarkStore.load(ProSettings(context))
        assertEquals(records, loaded)
        assertEquals(2, BenchmarkStore.load(s).size)
        assertTrue(s.lastBenchmarkAt > 0)
    }

    @Test
    fun llmBenchmarkStoreRoundTripsRealMetricFields() {
        val s = ProSettings(RuntimeEnvironment.getApplication())
        s.clearAll()
        val rec = LlmTestRecord(
            modelId = "qwen2.5-1.5b-instruct-q3km",
            modelName = "Qwen2.5-1.5B-Instruct Q3_K_M",
            termPass = true, dataPass = false, guardWarnings = 2,
            avgMs = 2345L, tokensPerSec = 21.5, peakRssMb = 1120L,
            excerpt = "测试输出", timestamp = 123456789L
        )
        LlmBenchmarkStore.save(s, listOf(rec))
        val loaded = LlmBenchmarkStore.load(s)
        assertEquals(1, loaded.size)
        assertEquals(rec.modelId, loaded[0].modelId)
        assertEquals(true, loaded[0].termPass)
        assertEquals(false, loaded[0].dataPass)
        assertEquals(2, loaded[0].guardWarnings)
        assertEquals(21.5, loaded[0].tokensPerSec!!, 0.001)
        assertEquals(1120L, loaded[0].peakRssMb)
        // 术语通过(1) + 结构化未通过(0) - 2 次约束器警告 × 0.25 = 0.5
        assertEquals(0.5, loaded[0].score, 0.001)
    }

    @Test
    fun llamaCliParsesRealPerfLineAndStripsBracketThinkingBlocks() {
        val prompt = "请解释 H8"
        val raw = "> $prompt\n[Start thinking]\n内部推理，不应展示 E5\n[End thinking]\nH8 是首选，评分 120。\n\n[ Prompt: 97.1 t/s | Generation: 13.8 t/s ]\n\nExiting...\n"
        val parsed = LlamaCli.parseOutput(raw, prompt)
        assertEquals("H8 是首选，评分 120。", parsed.text)
        assertEquals(13.8, parsed.generationTps!!, 0.001)
        assertEquals(97.1, parsed.promptTps!!, 0.001)
        val truncated = "> $prompt\n[Start thinking]\n只有未完成的思考 E5\n[ Prompt: 96.0 t/s | Generation: 16.0 t/s ]\n"
        assertEquals("", LlamaCli.parseOutput(truncated, prompt).text)
        assertEquals("H8 稳定", LlmGuard.cleanForDisplay("[Start thinking]E5[End thinking]H8 稳定"))
        val leaked = "> $prompt\nH8 是首选，评分 120。  user 棋盘 15×15，轮到白棋。\n[ Prompt: 90.0 t/s | Generation: 20.0 t/s ]\n"
        assertEquals("H8 是首选，评分 120。", LlamaCli.parseOutput(leaked, prompt).text)
        assertEquals("H8 是首选，推荐给黑棋。", LlmGuard.cleanForDisplay("H8 是首选，推荐给黑棋。  user 棋盘 15×15"))
        assertEquals(null, com.papergomoku.llm.ModelCatalog.byId(com.papergomoku.llm.ModelCatalog.DEEPSEEK_ID)?.chatTemplate)
    }
}
