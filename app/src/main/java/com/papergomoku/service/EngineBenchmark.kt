package com.papergomoku.service

import android.content.Context
import com.papergomoku.engine.BlupigEngine
import com.papergomoku.engine.EngineAssets
import com.papergomoku.engine.EngineException
import com.papergomoku.engine.GomokuEngine
import com.papergomoku.engine.PentaZenGroup
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.engine.RapfiEngine
import com.papergomoku.engine.AnalysisRequest
import com.papergomoku.model.Coord
import com.papergomoku.model.GameState
import com.papergomoku.model.Move
import com.papergomoku.model.Strength
import com.papergomoku.settings.ProSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class EngineTestRecord(
    val engineId: String,
    val engineName: String,
    val engineVersion: String,
    val boardSize: String,
    val passed: Int,
    val total: Int,
    val avgMs: Long,
    val note: String,
    val timestamp: Long,
    val wins: Int = 0,
    val losses: Int = 0,
    val draws: Int = 0,
    val selfPlayGames: Int = 0
) {
    val accuracy: Double get() = if (total > 0) passed * 100.0 / total else 0.0
    val selfPlayWinRate: Double? get() = if (selfPlayGames > 0) wins * 100.0 / selfPlayGames else null
}

object BenchmarkStore {
    fun save(settings: ProSettings, records: List<EngineTestRecord>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(JSONObject().apply {
                put("engineId", r.engineId); put("engineName", r.engineName); put("engineVersion", r.engineVersion)
                put("boardSize", r.boardSize); put("passed", r.passed); put("total", r.total)
                put("avgMs", r.avgMs); put("note", r.note); put("timestamp", r.timestamp)
                put("wins", r.wins); put("losses", r.losses); put("draws", r.draws); put("selfPlayGames", r.selfPlayGames)
            })
        }
        settings.lastBenchmarkJson = arr.toString()
        settings.lastBenchmarkAt = System.currentTimeMillis()
    }

    fun load(settings: ProSettings): List<EngineTestRecord> {
        val raw = settings.lastBenchmarkJson ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<EngineTestRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    EngineTestRecord(
                        o.optString("engineId"), o.optString("engineName"), o.optString("engineVersion"),
                        o.optString("boardSize"), o.optInt("passed"), o.optInt("total"),
                        o.optLong("avgMs"), o.optString("note"), o.optLong("timestamp"),
                        o.optInt("wins", 0), o.optInt("losses", 0), o.optInt("draws", 0), o.optInt("selfPlayGames", 0)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * 统一固定局面测试：
 *  - 15×15/20×20 的「立即成五」「必须封堵对手成五」与 15×15 空盘应手；PentaZen 仅跑 15×15，20×20 用例会明确记为不兼容；
 *  - 每个引擎在自身真实兼容的棋盘上独立运行，不兼容时不强行调用；
 *  - 记录通过数、平均耗时与备注，供模型管理页展示初测成绩；样本有限，不宣称完整棋力排名。
 */
class EngineBenchmarkRunner(
    private val context: Context,
    private val budgetMs: Long = 700L,
    private val rapfiBinaryOverride: File? = null,
    private val rapfiEngineDirOverride: File? = null,
    private val pentazenBinaryOverride: File? = null,
    private val blupigBinaryOverride: File? = null
) {
    private data class FixedCase(
        val id: String,
        val name: String,
        val size: Int,
        val stones: List<Move>,
        val analyzingColor: Int,
        val expectedMoves: Set<Pair<Int, Int>>? // null = 任意合法空点（空盘应手）
    )

    private fun b(x: Int, y: Int) = Move(x, y, GameState.BLACK)
    private fun w(x: Int, y: Int) = Move(x, y, GameState.WHITE)

    private fun cases(): List<FixedCase> {
        val win15 = listOf(
            FixedCase(
                "15-win", "黑方立即成五", 15,
                listOf(b(3, 7), w(10, 0), b(4, 7), w(11, 0), b(5, 7), w(10, 1), b(6, 7), w(11, 1)),
                GameState.BLACK, setOf(2 to 7, 7 to 7)
            ),
            FixedCase(
                "15-block", "白方封堵黑方成五", 15,
                listOf(b(3, 7), w(10, 0), b(4, 7), w(11, 0), b(5, 7), w(10, 1), b(6, 7)),
                GameState.WHITE, setOf(2 to 7, 7 to 7)
            ),
            FixedCase("15-opening", "空盘黑方应手", 15, emptyList(), GameState.BLACK, null),
            FixedCase(
                "20-win", "20路黑方立即成五", 20,
                listOf(b(8, 10), w(0, 0), b(9, 10), w(1, 0), b(10, 10), w(0, 1), b(11, 10), w(1, 1)),
                GameState.BLACK, setOf(7 to 10, 12 to 10)
            ),
            FixedCase(
                "20-block", "20路白方封堵黑方成五", 20,
                listOf(b(8, 10), w(0, 0), b(9, 10), w(1, 0), b(10, 10), w(0, 1), b(11, 10)),
                GameState.WHITE, setOf(7 to 10, 12 to 10)
            )
        )
        return win15
    }

    suspend fun run(onProgress: (String) -> Unit = {}): List<EngineTestRecord> = withContext(Dispatchers.Default) {
        val now = System.currentTimeMillis()
        val records = ArrayList<EngineTestRecord>()
        val benchEngines = ArrayList<BenchEngine>()
        // ---- Rapfi ----
        onProgress("正在测试 Rapfi 固定局面…")
        if (!EngineAssets.hasValidAssets(context)) {
            records.add(EngineTestRecord(ProAnalysisOrchestrator.RAPFI_ID, "Rapfi", "0.44.01", "15×15 / 20×20", 0, 0, 0L, "不可用：Rapfi 离线资源尚未下载/校验", now))
        } else {
            val engine = RapfiEngine(context, rapfiBinaryOverride, rapfiEngineDirOverride)
            records.addAll(runEngineGroup(ProAnalysisOrchestrator.RAPFI_ID, "Rapfi", "0.44.01", engine, cases(), now) { _, _, _, _ -> true to "" })
            benchEngines.add(BenchEngine(ProAnalysisOrchestrator.RAPFI_ID, "Rapfi", "0.44.01", engine) { c, r, _, _ -> c == r && c in 15..20 })
        }
        // ---- PentaZen ----
        onProgress("正在测试 PentaZen（15×15）固定局面…")
        val pz = PentaZenGroup(context, pentazenBinaryOverride)
        if (!(pentazenBinaryOverride?.isFile == true || pz.binariesPresent(context))) {
            records.add(EngineTestRecord(ProAnalysisOrchestrator.PENTAZEN_ID, "PentaZen", "0.4.18", "15×15", 0, 0, 0L, "不可用：PentaZen 二进制缺失", now))
        } else {
            records.addAll(runEngineGroup(ProAnalysisOrchestrator.PENTAZEN_ID, "PentaZen", "0.4.18", pz, cases().filter { it.size == 15 }, now) { c, r, s, a -> pz.compatibility(c, r, s, a) })
            benchEngines.add(BenchEngine(ProAnalysisOrchestrator.PENTAZEN_ID, "PentaZen", "0.4.18", pz) { c, r, s, a -> pz.compatibility(c, r, s, a).first })
        }
        // ---- blupig ----
        onProgress("正在测试 blupig（15–20 路正方形）固定局面…")
        val bp = BlupigEngine(context, blupigBinaryOverride)
        records.addAll(runEngineGroup(ProAnalysisOrchestrator.BLUPIG_ID, "blupig", "gomoku-git", bp, cases(), now) { c, r, _, _ -> bp.compatibility(c, r) })
        if (blupigBinaryOverride?.isFile == true || File(context.applicationInfo.nativeLibraryDir, "libblupig.so").isFile) {
            benchEngines.add(BenchEngine(ProAnalysisOrchestrator.BLUPIG_ID, "blupig", "gomoku-git", bp) { c, r, _, _ -> bp.compatibility(c, r).first })
        }

        // ---- 统一自对弈初测：交换先后手、低预算；不兼容的对局明确跳过 ----
        runSelfPlay(records, benchEngines, now, onProgress)
        onProgress("引擎初测完成：固定局面有效结果 ${records.sumOf { it.total }} 个，自对弈 ${records.sumOf { it.selfPlayGames } / 2} 局")
        records
    }

    private data class BenchEngine(
        val id: String,
        val name: String,
        val version: String,
        val engine: GomokuEngine,
        val compatible: (cols: Int, rows: Int, stones: List<Move>, analyzingColor: Int) -> Boolean
    )

    private data class SelfScore(var wins: Int = 0, var losses: Int = 0, var draws: Int = 0, var games: Int = 0)

    private data class GameOutcome(val winnerColor: Int?, val plies: Int, val note: String)

    private suspend fun runSelfPlay(
        records: ArrayList<EngineTestRecord>,
        engines: List<BenchEngine>,
        now: Long,
        onProgress: (String) -> Unit
    ) {
        if (engines.size < 2) {
            onProgress("可用引擎不足两个，跳过自对弈初测")
            return
        }
        val byId = engines.associateBy { it.id }

        suspend fun playPair(size: Int, a: BenchEngine, b: BenchEngine) {
            val label = "${size}×${size}"
            val sizeLabel = "$label 自对弈"
            // 每条记录只统计本对局组合内交换先后手的两局，不能用累计到多个对手的总战绩（否则求和会重复计局）。
            val aScore = SelfScore()
            val bScore = SelfScore()
            val errors = ArrayList<String>()
            for (game in 1..2) {
                val black = if (game == 1) a else b
                val white = if (game == 1) b else a
                val compB = black.compatible(size, size, emptyList(), GameState.BLACK)
                val compW = white.compatible(size, size, emptyList(), GameState.BLACK)
                if (!compB || !compW) {
                    errors.add("${black.name} vs ${white.name}：不兼容，已跳过")
                    continue
                }
                onProgress("自对弈 ${label}：${black.name}(黑) vs ${white.name}(白)，第 $game/2 局…")
                val out = playSelfPlayGame(size, black.engine, white.engine)
                aScore.games++
                bScore.games++
                if (out.note.isNotBlank()) errors.add("${black.name} vs ${white.name}：${out.note}")
                when (out.winnerColor) {
                    GameState.BLACK -> {
                        if (game == 1) { aScore.wins++; bScore.losses++ } else { bScore.wins++; aScore.losses++ }
                    }
                    GameState.WHITE -> {
                        if (game == 1) { bScore.wins++; aScore.losses++ } else { aScore.wins++; bScore.losses++ }
                    }
                    else -> { aScore.draws++; bScore.draws++ }
                }
            }
            val errNote = if (errors.isEmpty()) "" else "；" + errors.distinct().joinToString("；")
            val baseNote = "交换先后手各 1 局，每手预算 100ms / 最多 $SELF_PLAY_MAX_PLIES 手（截断和棋)；结果仅用于本机初测参考$errNote"
            for ((eng, sc, oppName) in listOf(Triple(a, aScore, b.name), Triple(b, bScore, a.name))) {
                records.add(
                    EngineTestRecord(
                        eng.id, eng.name, eng.version, sizeLabel,
                        passed = 0, total = 0, avgMs = 0L,
                        note = "对 $oppName 自对弈 ${sc.games} 局：${sc.wins}胜 ${sc.losses}负 ${sc.draws}和。$baseNote",
                        timestamp = now,
                        wins = sc.wins, losses = sc.losses, draws = sc.draws, selfPlayGames = sc.games
                    )
                )
            }
        }

        val ids15 = engines.map { it.id }
        for (i in ids15.indices) for (j in i + 1 until ids15.size) {
            currentCoroutineContext().ensureActive()
            playPair(15, engines[i], engines[j])
        }
        val rapfi = byId[ProAnalysisOrchestrator.RAPFI_ID]
        val blupig = byId[ProAnalysisOrchestrator.BLUPIG_ID]
        if (rapfi != null && blupig != null) {
            currentCoroutineContext().ensureActive()
            playPair(20, rapfi, blupig)
        }
    }

    private suspend fun playSelfPlayGame(size: Int, black: GomokuEngine, white: GomokuEngine): GameOutcome {
        val state = GameState(size, size)
        state.toMove = GameState.BLACK
        var note = ""
        for (ply in 0 until SELF_PLAY_MAX_PLIES) {
            currentCoroutineContext().ensureActive()
            if (state.findWinLine() != null || state.isFull()) break
            val engine = if (state.toMove == GameState.BLACK) black else white
            try {
                val rec = engine.analyze(
                    AnalysisRequest(
                        cols = size, rows = size, stones = state.stones(),
                        analyzingColor = state.toMove, strength = Strength.EASY,
                        timeBudgetMs = SELF_PLAY_MOVE_MS, maxDepthOverride = 6
                    )
                )
                if (rec.color != state.toMove || !state.inBoard(rec.x, rec.y) || state.stoneAt(rec.x, rec.y) != GameState.EMPTY) {
                    val msg = "${GameState.colorName(state.toMove)} 返回非法落点，局面记和"
                    note = if (note.isBlank()) msg else "$note；$msg"
                    break
                }
                state.place(rec.x, rec.y, rec.color)
                state.toMove = GameState.opponent(state.toMove)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException()
                val msg = "${GameState.colorName(state.toMove)} 引擎异常（${e.message ?: "未知错误"}），局面记和"
                note = if (note.isBlank()) msg else "$note；$msg"
                break
            }
        }
        val win = state.findWinLine()
        if (win != null) return GameOutcome(win.first().color, state.history.size, note)
        if (state.isFull()) return GameOutcome(null, state.history.size, if (note.isBlank()) "满盘和棋" else note)
        return GameOutcome(null, state.history.size, if (note.isBlank()) "$SELF_PLAY_MAX_PLIES 手截断和棋" else note)
    }

    companion object {
        private const val SELF_PLAY_MOVE_MS = 100L
        private const val SELF_PLAY_MAX_PLIES = 24
    }

    private suspend fun runEngineGroup(
        id: String, name: String, version: String, engine: GomokuEngine,
        allCases: List<FixedCase>, timestamp: Long,
        compatibility: (Int, Int, List<Move>, Int) -> Pair<Boolean, String>
    ): List<EngineTestRecord> {
        val results = ArrayList<EngineTestRecord>()
        val bySize = allCases.groupBy { it.size }
        for ((size, list) in bySize) {
            val boardSize = "${size}×${size}"
            var passed = 0
            var total = 0
            var timeSum = 0L
            val notes = ArrayList<String>()
            for (c in list) {
                currentCoroutineContext().ensureActive()
                val comp = compatibility(c.size, c.size, c.stones, c.analyzingColor)
                if (!comp.first) {
                    notes.add("${c.name}：不兼容（${comp.second}）")
                    continue
                }
                val req = AnalysisRequest(
                    cols = c.size, rows = c.size, stones = c.stones, analyzingColor = c.analyzingColor,
                    strength = Strength.STRONGEST, timeBudgetMs = budgetMs, maxDepthOverride = 18
                )
                try {
                    val rec = engine.analyze(req)
                    total++
                    timeSum += rec.elapsedMs
                    val ok = if (c.expectedMoves == null) true else c.expectedMoves.contains(rec.x to rec.y)
                    if (ok) passed++ else notes.add("${c.name}：返回 ${Coord.name(rec.x, rec.y)}，不在期望集合${c.expectedMoves?.joinToString("、") { Coord.name(it.first, it.second) } ?: ""}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    total++
                    notes.add("${c.name}：${e.message ?: "失败"}")
                }
            }
            if (total > 0) {
                results.add(
                    EngineTestRecord(
                        id, name, version, boardSize, passed, total,
                        if (total > 0) timeSum / total else 0L,
                        notes.joinToString("；").ifEmpty { "固定局面全部通过" }, timestamp
                    )
                )
            } else if (notes.isNotEmpty()) {
                results.add(EngineTestRecord(id, name, version, boardSize, 0, 0, 0L, notes.joinToString("；"), timestamp))
            }
        }
        if (results.isEmpty()) {
            results.add(EngineTestRecord(id, name, version, "—", 0, 0, 0L, "不可用/不兼容：${compatibility(15, 15, emptyList(), GameState.BLACK).second}", timestamp))
        }
        return results
    }
}