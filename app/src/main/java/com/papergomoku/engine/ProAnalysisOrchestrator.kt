package com.papergomoku.engine

import android.content.Context
import com.papergomoku.llm.LlamaCli
import com.papergomoku.llm.LlmGuard
import com.papergomoku.llm.LocalModelSpec
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.CandidateInfo
import com.papergomoku.model.CoachReport
import com.papergomoku.model.EngineOpinion
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmOpinion
import com.papergomoku.model.LlmStage
import com.papergomoku.model.Move
import com.papergomoku.model.ProAnalysisResult
import com.papergomoku.model.Strength
import com.papergomoku.model.TacticalAnalysis
import com.papergomoku.model.ThreatDetector
import com.papergomoku.model.ThreatKind
import com.papergomoku.model.WinRateEstimate
import com.papergomoku.model.WinRateEstimator
import com.papergomoku.settings.ProSettings
import com.papergomoku.system.SystemMonitor
import com.papergomoku.system.SystemSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale

data class ProProgress(
    val stage: String,
    val detail: String,
    val step: Int,
    val totalSteps: Int
)

data class VerifierSlot(
    val id: String,
    val name: String,
    val version: String,
    val role: String,
    val engine: GomokuEngine,
    val compatibility: (cols: Int, rows: Int, stones: List<Move>, analyzingColor: Int) -> Pair<Boolean, String>
)

/**
 * v2.0 三引擎专业分析编排器：
 *  - 主力 Rapfi（任意 5–40 矩形适配，分段时明确标注）；
 *  - 独立验证 PentaZen（仅 15×15 正方形 + 标准交替轮到分析方）；
 *  - 补充分析 blupig（仅 15–20 正方形，任意颜色分布）；
 *  - 不兼容的引擎明确跳过并记录原因，绝不把它们强行套到错误尺寸/矩形上；
 *  - 候选点来自真实引擎输出（Rapfi 禁用前序候选后重跑 / 第二三引擎首选 / 复核搜索），
 *    只有在可用引擎输出不足 3 个时才用确定性棋型扫描补位并明确标注「非引擎」；
 *  - 引擎明显分歧时（High 及以上）用 Rapfi 做额外禁用复核搜索；
 *  - 本地三语言模型只在档位允许、资源允许且模型已校验时实际推理；输出经过坐标/百分比/指标清洗。
 */
class ProAnalysisOrchestrator(
    private val context: Context,
    private val primary: GomokuEngine,
    private val verifiers: List<VerifierSlot>,
    private val llmRunner: LlamaCli = LlamaCli(context),
    private val modelManager: ModelDownloadManager = ModelDownloadManager(context),
    private val settings: ProSettings = ProSettings(context),
    private val snapshotProvider: () -> SystemSnapshot = { SystemMonitor.snapshot(context) }
) {

    private data class VerifierOutcome(
        val slot: VerifierSlot?,
        val compatible: Boolean,
        val result: Result<Recommendation>?,
        val note: String
    )

    private data class CoreBuild(
        val primary: Recommendation,
        val candidates: List<CandidateInfo>,
        val engineOpinions: List<EngineOpinion>,
        val divergence: Boolean,
        val divergenceNote: String,
        val advantageColor: Int?,
        val advantageText: String,
        val winRate: WinRateEstimate?,
        val stageNotes: List<String>,
        val threatText: String
    )

    suspend fun analyze(
        state: GameState,
        tier: AnalysisTier,
        onProgress: (ProProgress) -> Unit = {},
        onPartial: (ProAnalysisResult) -> Unit = {}
    ): ProAnalysisResult = withContext(Dispatchers.Default) {
        val cols = state.cols
        val rows = state.rows
        val analyzingColor = state.toMove
        val stones = state.stones()
        if (state.findWinLine() != null) {
            throw EngineException("棋局已经出现五连，已结束的局面不再推荐正常落点")
        }
        if (state.isFull()) throw EngineException("棋盘已满，没有可落点")
        val startedAt = System.nanoTime()
        val snapshot = runCatching { snapshotProvider() }.getOrElse {
            SystemSnapshot(0, 0, false, null, null, false, false, 1)
        }
        val resourceNotes = ArrayList<String>()
        val verifierGate = SystemMonitor.verifierGate(snapshot)
        val llmGate = SystemMonitor.llmGate(snapshot, tier.label)
        val canUseVerifiers = verifierGate.allowed
        if (!verifierGate.allowed) resourceNotes.add(verifierGate.reason)

        val totalSteps = 3 +
            (if (tier.useSecondEngine || tier.useThirdEngine) 1 else 0) +
            (if (tier.extraValidation) 1 else 0) +
            (if (tier.needsLlm) 1 else 0) +
            (if (tier == AnalysisTier.ULTRA_MAX) 1 else 0)

        onProgress(ProProgress("棋型扫描", "计算连子、成五点、活四/冲四/活三/眠三与双威胁…", 1, totalSteps))
        val tactical = ThreatDetector.analyze(cols, rows, stones, analyzingColor)
        currentCoroutineContext().ensureActive()

        // ---------------- 第一阶段：主力引擎 + 兼容的第二/第三引擎（并行独立搜索） ----------------
        onProgress(
            ProProgress(
                "专业引擎",
                "Rapfi 搜索中：预算 ${tier.rapfiPrimaryMs}ms / 深度上限 ${tier.maxDepth}" +
                    if (tier.useSecondEngine || tier.useThirdEngine) "；兼容的验证引擎同时独立分析" else "；Instant 仅主力引擎",
                2, totalSteps
            )
        )
        val primaryRequest = AnalysisRequest(
            cols = cols, rows = rows, stones = stones, analyzingColor = analyzingColor,
            strength = Strength.STRONGEST, banned = emptyList(),
            timeBudgetMs = tier.rapfiPrimaryMs, maxDepthOverride = tier.maxDepth
        )
        val verifierOutcomes = ArrayList<VerifierOutcome>()
        val primaryRec: Recommendation = coroutineScope {
            val primaryJob = async(Dispatchers.IO) {
                try {
                    Result.success(primary.analyze(primaryRequest))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isActive) throw CancellationException()
                    Result.failure<Recommendation>(e)
                }
            }
            val verifierJobs = verifiers.mapIndexed { index, slot ->
                val tierAllows = if (index == 0) tier.useSecondEngine else tier.useThirdEngine
                val enabled = settings.isVerifierEnabled(slot.id)
                if (!tierAllows) {
                    slot to null
                } else if (!enabled) {
                    slot to null
                } else {
                    val comp = slot.compatibility(cols, rows, stones, analyzingColor)
                    if (!comp.first) {
                        slot to null
                    } else if (!canUseVerifiers) {
                        slot to null
                    } else {
                        val job = async(Dispatchers.IO) {
                            try {
                                Result.success(
                                    slot.engine.analyze(
                                        AnalysisRequest(
                                            cols, rows, stones, analyzingColor, Strength.STRONGEST,
                                            timeBudgetMs = tier.verifierTimeMs, maxDepthOverride = tier.maxDepth
                                        )
                                    )
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (!isActive) throw CancellationException()
                                Result.failure<Recommendation>(e)
                            }
                        }
                        slot to job
                    }
                }
            }
            val primaryResult = primaryJob.await()
            if (primaryResult.isFailure) {
                val err = primaryResult.exceptionOrNull()
                throw EngineException("主力引擎 Rapfi 失败：${err?.message ?: "未知错误"}")
            }
            val rec = primaryResult.getOrThrow()
            validateRecommendation(rec, cols, rows, stones, analyzingColor, emptyList(), "Rapfi")
            for (index in verifiers.indices) {
                val slot = verifiers[index]
                val tierAllows = if (index == 0) tier.useSecondEngine else tier.useThirdEngine
                val enabled = settings.isVerifierEnabled(slot.id)
                val comp = slot.compatibility(cols, rows, stones, analyzingColor)
                val pair = verifierJobs[index].second
                val outcome = when {
                    !comp.first -> VerifierOutcome(slot, false, null, "不兼容：${comp.second}")
                    !tierAllows -> VerifierOutcome(slot, comp.first, null, "未参与：${tier.label} 档位不调用该引擎")
                    !enabled -> VerifierOutcome(slot, comp.first, null, "手动模式已停用")
                    !canUseVerifiers -> VerifierOutcome(slot, true, null, "资源降载：${verifierGate.reason}")
                    pair == null -> VerifierOutcome(slot, comp.first, null, "未运行")
                    else -> {
                        val result = pair.await()
                        if (result.isSuccess) {
                            val r = result.getOrThrow()
                            val valid = runCatching {
                                validateRecommendation(r, cols, rows, stones, analyzingColor, emptyList(), slot.name)
                            }.isSuccess
                            if (valid) VerifierOutcome(slot, true, result, "参与独立分析")
                            else VerifierOutcome(slot, true, null, "返回了无效/越界/已占用坐标，已丢弃")
                        } else {
                            VerifierOutcome(slot, true, null, "不可用：${result.exceptionOrNull()?.message ?: "未知错误"}")
                        }
                    }
                }
                verifierOutcomes.add(outcome)
            }
            rec
        }
        currentCoroutineContext().ensureActive()

        val stageNotes = ArrayList<String>()
        stageNotes.add(
            "Rapfi：${primaryRec.modeDescription()}，耗时 ${primaryRec.elapsedMs}ms" +
                (primaryRec.depth?.let { "，深度 $it" } ?: "") +
                (primaryRec.nodes?.let { "，节点 $it" } ?: "") +
                (primaryRec.evalText?.let { "，评分 $it" } ?: "")
        )
        for (o in verifierOutcomes) {
            val slot = o.slot
            if (o.compatible && o.result?.isSuccess == true) {
                val r = o.result.getOrThrow()
                stageNotes.add("${slot?.name ?: "验证引擎"}：首选 ${r.coord}，耗时 ${r.elapsedMs}ms" +
                    (r.depth?.let { "，深度 $it" } ?: "") + (r.nodes?.let { "，节点 $it" } ?: ""))
            }
        }

        // ---------------- 第二阶段：Rapfi 禁用前序候选，生成第 2/3 候选 ----------------
        val altRecs = ArrayList<Recommendation>()
        val seenMoves = ArrayList<Pair<Int, Int>>()
        seenMoves.add(primaryRec.x to primaryRec.y)
        val banNotes = ArrayList<String>()
        for ((idx, ms) in tier.rapfiAlternativesMs.withIndex()) {
            currentCoroutineContext().ensureActive()
            val label = "备选 ${idx + 2}"
            val rec = try {
                primary.analyze(
                    AnalysisRequest(
                        cols, rows, stones, analyzingColor, Strength.STRONGEST,
                        banned = seenMoves.toList(), timeBudgetMs = ms, maxDepthOverride = tier.maxDepth
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException()
                banNotes.add("Rapfi $label 搜索失败：${e.message ?: "未知错误"}")
                null
            }
            if (rec != null) {
                val valid = runCatching {
                    validateRecommendation(rec, cols, rows, stones, analyzingColor, seenMoves, "Rapfi $label")
                }.isSuccess
                if (valid && seenMoves.none { it.first == rec.x && it.second == rec.y }) {
                    altRecs.add(rec)
                    seenMoves.add(rec.x to rec.y)
                } else {
                    banNotes.add("Rapfi $label 未给出新的有效空点（可能被禁或被忽略），未计入候选")
                }
            }
        }

        // ---------------- 第三阶段：识别分歧并做额外深搜复核 ----------------
        val engineTops = ArrayList<Triple<String, String, Pair<Int, Int>>>()
        engineTops.add(Triple("Rapfi", "Rapfi", primaryRec.x to primaryRec.y))
        for (o in verifierOutcomes) {
            if (o.compatible && o.result?.isSuccess == true) {
                val r = o.result.getOrThrow()
                engineTops.add(Triple(o.slot?.name ?: "verifier", o.slot?.name ?: "verifier", r.x to r.y))
            }
        }
        val distinctTopMoves = engineTops.map { it.third }.distinct()
        val divergence = engineTops.size >= 2 && distinctTopMoves.size >= 2
        val divergenceNote = when {
            engineTops.size < 2 -> "未形成多引擎交叉验证：只有主力引擎给出有效结果（其它引擎不兼容、未下载或被停用）"
            divergence -> "引擎首选存在分歧：" + engineTops.joinToString("；") { "${it.first}→${com.papergomoku.model.Coord.name(it.third.first, it.third.second)}" }
            else -> "参与的有效引擎首选一致：" + engineTops.joinToString("；") { "${it.first}→${com.papergomoku.model.Coord.name(it.third.first, it.third.second)}" }
        }
        val verificationNotes = ArrayList<String>(banNotes)
        val extraRecs = ArrayList<Recommendation>()
        if (divergence && tier.extraValidation) {
            if (!canUseVerifiers) {
                verificationNotes.add("资源降载，跳过争议点的额外深搜复核")
            } else {
                val challengers = engineTops.drop(1).map { it.third }.distinct()
                    .filter { it != (primaryRec.x to primaryRec.y) }.take(2)
                val extraBudget = (tier.rapfiPrimaryMs / 3).coerceIn(800L, 5000L)
                val banned = ArrayList<Pair<Int, Int>>()
                banned.add(primaryRec.x to primaryRec.y)
                onProgress(
                    ProProgress(
                        "分歧复核", "检测到引擎首选不同，Rapfi 额外深搜复核 ${challengers.size} 个争议点（单次预算 ${extraBudget}ms）",
                        3, totalSteps
                    )
                )
                for (ch in challengers) {
                    currentCoroutineContext().ensureActive()
                    val chName = com.papergomoku.model.Coord.name(ch.first, ch.second)
                    try {
                        val r = primary.analyze(
                            AnalysisRequest(
                                cols, rows, stones, analyzingColor, Strength.STRONGEST,
                                banned = banned.toList(), timeBudgetMs = extraBudget, maxDepthOverride = tier.maxDepth
                            )
                        )
                        val valid = runCatching {
                            validateRecommendation(r, cols, rows, stones, analyzingColor, banned, "Rapfi 复核")
                        }.isSuccess
                        if (valid) {
                            val rName = r.coord
                            if (r.x == ch.first && r.y == ch.second) {
                                verificationNotes.add("额外搜索复核：禁用 ${banned.joinToString("、") { com.papergomoku.model.Coord.name(it.first, it.second) }} 后，Rapfi 选择了争议点 $chName（支持该挑战点，深度 ${r.depth ?: "未报告"}）")
                            } else {
                                verificationNotes.add("额外搜索复核：禁用 ${banned.joinToString("、") { com.papergomoku.model.Coord.name(it.first, it.second) }} 后，Rapfi 选择 $rName，未选择争议点 $chName（深度 ${r.depth ?: "未报告"}）")
                            }
                            if (seenMoves.none { it.first == r.x && it.second == r.y }) extraRecs.add(r)
                        } else {
                            verificationNotes.add("额外搜索复核：Rapfi 对争议点 $chName 的复核未返回新的有效点")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (!currentCoroutineContext().isActive) throw CancellationException()
                        verificationNotes.add("额外搜索复核失败（$chName）：${e.message ?: "未知错误"}")
                    }
                    banned.add(ch)
                }
            }
        } else if (divergence) {
            verificationNotes.add("${tier.label} 档位未启用额外深搜复核；可切到 High 及以上档位进一步验证争议点")
        }

        // ---------------- 构建引擎意见与候选（初版，Ultra 会在持续深入后重建） ----------------
        var currentPrimary = primaryRec
        var currentAlts = altRecs.toList()
        var currentExtra = extraRecs.toList()
        val engineOpinions = buildEngineOpinions(tier, primaryRec, verifierOutcomes, canUseVerifiers)

        fun buildCore(primaryNow: Recommendation): CoreBuild {
            return buildCore(
                cols, rows, stones, analyzingColor, tier, primaryNow, currentAlts, currentExtra,
                engineOpinions, tactical, divergence, divergenceNote,
                verificationNotes.toList(), stageNotes.toList(), snapshot
            )
        }

        var core = buildCore(currentPrimary)
        fun makeResult(
            coreBuild: CoreBuild,
            llmOpinions: List<LlmOpinion>,
            partial: Boolean,
            cancelled: Boolean = false,
            resourceNote: String = buildResourceNote(snapshot, llmGate, verifierGate)
        ): ProAnalysisResult {
            val elapsed = (System.nanoTime() - startedAt) / 1_000_000L
            return ProAnalysisResult(
                id = startedAt,
                cols = cols, rows = rows, analyzingColor = analyzingColor, tier = tier,
                createdAt = System.currentTimeMillis(),
                candidates = coreBuild.candidates,
                engineOpinions = coreBuild.engineOpinions,
                divergence = coreBuild.divergence,
                divergenceNote = coreBuild.divergenceNote,
                verificationNotes = verificationNotes.toList(),
                threats = tactical,
                advantageColor = coreBuild.advantageColor,
                advantageText = coreBuild.advantageText,
                evalText = coreBuild.primary.evalText,
                winRate = coreBuild.winRate,
                llmOpinions = llmOpinions,
                stageNotes = coreBuild.stageNotes,
                elapsedMsTotal = elapsed,
                resourceNote = resourceNote,
                partial = partial,
                cancelled = cancelled
            )
        }
        val pendingLlm = pendingLlmOpinions(tier, "等待/尚未进入语言模型阶段")

        // ---------------- Ultra Max：暂停可中断的持续深入阶段（真实重复搜索并更新指标） ----------------
        if (tier == AnalysisTier.ULTRA_MAX) {
            onPartial(makeResult(core, pendingLlm, partial = true))
            for (round in 1..2) {
                currentCoroutineContext().ensureActive()
                val roundMs = (tier.rapfiPrimaryMs * 2 / 3).coerceAtLeast(5000L)
                onProgress(
                    ProProgress(
                        "Ultra Max 持续深入",
                        "第 $round/2 轮深入搜索：Rapfi 预算 ${roundMs}ms（随时可停止，停止后返回已完成的最佳结果）",
                        4, totalSteps
                    )
                )
                try {
                    val deeper = primary.analyze(
                        AnalysisRequest(
                            cols, rows, stones, analyzingColor, Strength.STRONGEST,
                            banned = emptyList(), timeBudgetMs = roundMs, maxDepthOverride = 99
                        )
                    )
                    validateRecommendation(deeper, cols, rows, stones, analyzingColor, emptyList(), "Rapfi Ultra 深入")
                    val old = currentPrimary
                    if (deeper.x != old.x || deeper.y != old.y) {
                        currentExtra = currentExtra + old
                        verificationNotes.add("Ultra Max 第 $round 轮深入搜索更新首选：${old.coord} → ${deeper.coord}（更深搜索得出，旧首选保留为候选供对比）")
                    } else {
                        verificationNotes.add("Ultra Max 第 $round 轮深入搜索：首选仍为 ${deeper.coord}，深度 ${deeper.depth ?: "未报告"}，节点 ${deeper.nodes ?: "未报告"}")
                    }
                    currentPrimary = deeper
                    stageNotes.add("Ultra Max 第 $round 轮：Rapfi 耗时 ${deeper.elapsedMs}ms，深度 ${deeper.depth ?: "未报告"}，节点 ${deeper.nodes ?: "未报告"}" +
                        (deeper.evalText?.let { "，评分 $it" } ?: ""))
                    core = buildCore(currentPrimary)
                    onPartial(makeResult(core, pendingLlm, partial = true))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!currentCoroutineContext().isActive) throw CancellationException()
                    verificationNotes.add("Ultra Max 第 $round 轮深入搜索失败：${e.message ?: "未知错误"}")
                }
            }
        }

        // 在调用耗时的本地语言模型前，先回调一次“引擎阶段已完成”的结果，便于用户取消后仍有真实可用结果。
        val engineStagePartial = makeResult(core, pendingLlm, partial = true)
        if (tier.needsLlm) onPartial(engineStagePartial)
        currentCoroutineContext().ensureActive()

        // ---------------- 第四阶段：本地语言模型协同（真实推理 + 输出约束） ----------------
        val llmOpinions: List<LlmOpinion> = if (!tier.needsLlm) {
            pendingLlmOpinions(tier, "未参与：${tier.label} 档位不调用语言模型")
        } else if (!llmGate.allowed) {
            resourceNotes.add(llmGate.reason)
            pendingLlmOpinions(tier, "未参与：${llmGate.reason}")
        } else {
            onProgress(ProProgress("本地语言模型", "准备根据结构化结果生成中文解释与审查…", totalSteps, totalSteps))
            runLlmStage(
                tier = tier,
                core = core,
                stones = stones,
                cols = cols,
                rows = rows,
                analyzingColor = analyzingColor,
                snapshot = snapshot,
                onProgress = onProgress,
                totalSteps = totalSteps,
                llmGateReason = llmGate.reason
            )
        }
        val finalResult = makeResult(core, llmOpinions, partial = false)
        finalResult
    }

    // ------------------------------------------------------------------ 结果构建

    private fun buildCore(
        cols: Int, rows: Int, stones: List<Move>, analyzingColor: Int, tier: AnalysisTier,
        primary: Recommendation, altRecs: List<Recommendation>, extraRecs: List<Recommendation>,
        engineOpinions: List<EngineOpinion>, tactical: TacticalAnalysis,
        divergence: Boolean, divergenceNote: String, verificationNotes: List<String>,
        stageNotes: List<String>, snapshot: SystemSnapshot
    ): CoreBuild {
        val map = LinkedHashMap<Long, CandidateInfo>()
        fun key(x: Int, y: Int): Long = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)
        fun tacticalReason(x: Int, y: Int): String {
            if (tactical.mustBlock.any { it.first == x && it.second == y }) return "该点封堵对手的立即成五点（必须防守）"
            if (tactical.opponentOpenFourDanger.any { it.first == x && it.second == y }) return "该点阻止对手下一手形成活四"
            val info = ThreatDetector.classifyPlacement(cols, rows, stones, x, y, analyzingColor)
            return when (info.kind) {
                ThreatKind.FIVE -> "落在该点可直接形成五连"
                ThreatKind.DOUBLE_FOUR, ThreatKind.DOUBLE_THREE, ThreatKind.FOUR_THREE,
                ThreatKind.OPEN_FOUR, ThreatKind.FOUR, ThreatKind.OPEN_THREE, ThreatKind.SLEEP_THREE ->
                    "棋型验证：落子后可形成${info.kind!!.label}"
                null -> "引擎搜索给出的高价值落点"
            }
        }
        fun add(
            x: Int, y: Int, source: String, explanationPrefix: String,
            evalText: String? = null, score: Double? = null, depth: Int? = null, nodes: Long? = null,
            fromEngine: Boolean = true
        ) {
            val k = key(x, y)
            val existing = map[k]
            if (existing != null) {
                if (source !in existing.sources) {
                    map[k] = existing.copy(
                        sources = existing.sources + source,
                        evalText = existing.evalText ?: evalText,
                        score = existing.score ?: score,
                        depth = existing.depth ?: depth,
                        nodes = existing.nodes ?: nodes
                    )
                }
                return
            }
            val prefix = if (explanationPrefix.isBlank()) "" else "$explanationPrefix；"
            map[k] = CandidateInfo(
                x = x, y = y, rank = 0, color = analyzingColor,
                sources = listOf(source), evalText = evalText, score = score,
                depth = depth, nodes = nodes, fromEngine = fromEngine,
                explanation = prefix + tacticalReason(x, y)
            )
        }
        add(
            primary.x, primary.y, "Rapfi 首选", "",
            primary.evalText, primary.evalScore, primary.depth, primary.nodes
        )
        altRecs.forEachIndexed { i, r ->
            add(
                r.x, r.y, "Rapfi 备选 ${i + 2}（禁用前序候选后搜索）", "禁用前序候选后 Rapfi 的真实备选",
                r.evalText, r.evalScore, r.depth, r.nodes
            )
        }
        for (op in engineOpinions) {
            if (op.available && op.engineId != RAPFI_ID && op.x != null && op.y != null) {
                add(
                    op.x, op.y, "${op.engineName} 首选（${op.role}）", "独立引擎 ${op.engineName} 的首选",
                    op.evalText, op.evalScore, op.depth, op.nodes
                )
            }
        }
        extraRecs.forEachIndexed { i, r ->
            add(
                r.x, r.y, "Rapfi 复核/前轮候选 $i", "Rapfi 复核或 Ultra 前轮高价值落点",
                r.evalText, r.evalScore, r.depth, r.nodes
            )
        }
        // 只有真实引擎候选不足 3 个时，才用确定性棋型候选补位，且明确标注非引擎
        if (map.size < 3) {
            for (info in tactical.candidateMoves) {
                if (map.size >= 3) break
                if (map.containsKey(key(info.x, info.y))) continue
                add(
                    info.x, info.y, "棋型验证候选（非引擎输出）",
                    "可用引擎候选不足 3 个，由确定性棋型扫描补充，非专业引擎落点",
                    fromEngine = false
                )
            }
        }
        val candidates = map.values.mapIndexed { i, c -> c.copy(rank = i + 1) }.take(3)
        val best = candidates.first()

        val evalScore = primary.evalScore
        val (advColor, advText) = when {
            evalScore == null -> null to "无法判断优势方：Rapfi 未返回可解析评分"
            evalScore >= 900_000 -> analyzingColor to "${GameState.colorName(analyzingColor)}（分析方）呈必胜级优势（Rapfi 评分 ${primary.evalText ?: evalScore}）"
            evalScore <= -900_000 -> GameState.opponent(analyzingColor) to "${GameState.colorName(GameState.opponent(analyzingColor))}呈必胜级优势（Rapfi 评分 ${primary.evalText ?: evalScore}，分析方视角）"
            kotlin.math.abs(evalScore) <= 120 -> null to "接近均势（Rapfi 评分 ${primary.evalText ?: evalScore}，分析方视角）"
            evalScore > 0 -> {
                val deg = if (evalScore >= 500) "明显优势" else "小幅优势"
                analyzingColor to "${GameState.colorName(analyzingColor)}（分析方）${deg}（Rapfi 评分 ${primary.evalText ?: evalScore}）"
            }
            else -> {
                val deg = if (evalScore <= -500) "明显优势" else "小幅优势"
                GameState.opponent(analyzingColor) to "${GameState.colorName(GameState.opponent(analyzingColor))}${deg}（Rapfi 评分 ${primary.evalText ?: evalScore}，分析方视角）"
            }
        }
        val winRate = WinRateEstimator.estimate(evalScore, analyzingColor, tactical)
        val threatText = buildString {
            val blackText = tactical.black.threats.take(4).joinToString("；") { it.description }.ifEmpty { "暂未扫描到明显棋型" }
            val whiteText = tactical.white.threats.take(4).joinToString("；") { it.description }.ifEmpty { "暂未扫描到明显棋型" }
            append("黑方：").append(blackText).append("。白方：").append(whiteText)
            if (tactical.mustBlock.isNotEmpty()) {
                append("。必须防守点：").append(tactical.mustBlock.joinToString("、") { com.papergomoku.model.Coord.name(it.first, it.second) })
            }
            if (tactical.opponentOpenFourDanger.isNotEmpty()) {
                append("。对手可成活四的危险点：").append(tactical.opponentOpenFourDanger.joinToString("、") { com.papergomoku.model.Coord.name(it.first, it.second) })
            }
        }
        return CoreBuild(primary, candidates, engineOpinions, divergence, divergenceNote, advColor, advText, winRate, stageNotes, threatText)
    }

    private fun buildEngineOpinions(
        tier: AnalysisTier,
        primaryRec: Recommendation,
        verifierOutcomes: List<VerifierOutcome>,
        canUseVerifiers: Boolean
    ): List<EngineOpinion> {
        val list = ArrayList<EngineOpinion>()
        list.add(
            EngineOpinion(
                engineId = RAPFI_ID,
                engineName = "Rapfi",
                engineVersion = "0.44.01",
                role = "主力引擎",
                compatible = true,
                available = true,
                x = primaryRec.x, y = primaryRec.y,
                evalScore = primaryRec.evalScore, evalText = primaryRec.evalText,
                depth = primaryRec.depth, nodes = primaryRec.nodes, speed = primaryRec.speed,
                elapsedMs = primaryRec.elapsedMs,
                note = primaryRec.modeDescription() + " · Freestyle 无禁手"
            )
        )
        for (o in verifierOutcomes) {
            val slot = o.slot ?: continue
            val success = o.result?.isSuccess == true
            if (success) {
                val r = o.result.getOrThrow()
                list.add(
                    EngineOpinion(
                        engineId = slot.id, engineName = slot.name, engineVersion = slot.version,
                        role = slot.role, compatible = true, available = true,
                        x = r.x, y = r.y, evalScore = r.evalScore, evalText = r.evalText,
                        depth = r.depth, nodes = r.nodes, speed = r.speed, elapsedMs = r.elapsedMs,
                        note = o.note
                    )
                )
            } else {
                list.add(
                    EngineOpinion(
                        engineId = slot.id, engineName = slot.name, engineVersion = slot.version,
                        role = slot.role, compatible = o.compatible, available = false,
                        note = o.note
                    )
                )
            }
        }
        return list
    }

    private fun buildResourceNote(
        snapshot: SystemSnapshot,
        llmGate: SystemMonitor.LlmGate,
        verifierGate: SystemMonitor.LlmGate
    ): String {
        val sb = StringBuilder()
        sb.append("系统实测：").append(snapshot.summary())
        sb.append("；语言模型调度：").append(if (llmGate.allowed) "允许" else "跳过（${llmGate.reason}）")
        if (!verifierGate.allowed) sb.append("；验证引擎降载：${verifierGate.reason}")
        return sb.toString()
    }

    private fun pendingLlmOpinions(tier: AnalysisTier, reason: String): List<LlmOpinion> {
        return ModelCatalog.models.mapIndexed { index, spec ->
            val participates = when (tier.llmStage) {
                LlmStage.NONE -> false
                LlmStage.PRIMARY_ONLY -> index == 0
                LlmStage.ALL -> true
            }
            LlmOpinion(
                role = spec.role, modelId = spec.id, modelName = spec.displayName,
                available = false,
                error = if (!participates && reason.startsWith("等待")) "未参与：${tier.label} 档位不调用该模型" else reason
            )
        }
    }

    // ------------------------------------------------------------------ 语言模型阶段

    private suspend fun runLlmStage(
        tier: AnalysisTier,
        core: CoreBuild,
        stones: List<Move>,
        cols: Int,
        rows: Int,
        analyzingColor: Int,
        snapshot: SystemSnapshot,
        onProgress: (ProProgress) -> Unit,
        totalSteps: Int,
        llmGateReason: String
    ): List<LlmOpinion> {
        val allowedCoords = buildAllowedCoords(core, stones, cols, rows)
        val percents = core.winRate?.let { setOf(it.blackLow, it.blackHigh, it.whiteLow, it.whiteHigh) } ?: emptySet()
        val metrics = buildAllowedMetrics(core)
        val facts = buildFactSheet(core, stones, cols, rows, analyzingColor)
        val system = "你是安卓离线五子棋分析助手的本地语言模型。只能使用用户消息提供的真实结构化数据；严禁编造棋盘坐标、胜率、节点数、搜索深度、排名或引擎结果。用简洁、准确的中文回答，不要输出Markdown表格。"
        val outcomes = ArrayList<LlmOpinion>()
        var primarySanitized = ""
        val activeIndexes = when (tier.llmStage) {
            LlmStage.NONE -> emptySet()
            LlmStage.PRIMARY_ONLY -> setOf(0)
            LlmStage.ALL -> setOf(0, 1, 2)
        }
        val threads = SystemMonitor.suggestedThreads(snapshot).coerceAtLeast(1)
        for ((index, spec) in ModelCatalog.models.withIndex()) {
            if (index !in activeIndexes) {
                outcomes.add(
                    LlmOpinion(
                        role = spec.role, modelId = spec.id, modelName = spec.displayName,
                        available = false,
                        error = "未参与：${tier.label} 档位不调用${if (index == 0) "更多" else "该"}语言模型"
                    )
                )
                continue
            }
            if (!settings.isModelEnabled(spec.id)) {
                outcomes.add(
                    LlmOpinion(
                        role = spec.role, modelId = spec.id, modelName = spec.displayName,
                        available = false, error = "手动模式已停用该模型"
                    )
                )
                continue
            }
            if (!modelManager.isReady(spec) || !llmRunner.modelAvailable(spec)) {
                outcomes.add(
                    LlmOpinion(
                        role = spec.role, modelId = spec.id, modelName = spec.displayName,
                        available = false, error = "未下载或未通过完整性校验（请在「引擎·模型」页下载）"
                    )
                )
                continue
            }
            if (!llmRunner.binaryAvailable()) {
                outcomes.add(
                    LlmOpinion(
                        role = spec.role, modelId = spec.id, modelName = spec.displayName,
                        available = false, error = "本地推理组件 libllama-cli.so 缺失，请重新安装 APK"
                    )
                )
                continue
            }
            onProgress(
                ProProgress(
                    "本地语言模型",
                    "${spec.role} ${spec.displayName} 正在本机 CPU 推理（llama.cpp，$threads 线程，预算 ${tier.maxLlmTokens} tokens）…",
                    totalSteps, totalSteps
                )
            )
            val prompt = when (index) {
                0 -> buildPrimaryPrompt(facts)
                1 -> buildReviewerPrompt(facts, primarySanitized)
                else -> buildSupplementPrompt(facts)
            }
            try {
                val llmCtx = currentCoroutineContext()
                val run = llmRunner.generate(
                    spec = spec,
                    system = system,
                    prompt = prompt,
                    maxTokens = tier.maxLlmTokens,
                    timeoutMs = if (tier == AnalysisTier.EXTRA_HIGH || tier == AnalysisTier.ULTRA_MAX) 120_000L else 75_000L,
                    threads = threads,
                    isCancelled = { !llmCtx.isActive }
                )
                val guarded = LlmGuard.sanitize(run.text, allowedCoords, percents, metrics)
                if (index == 0) primarySanitized = guarded.text
                outcomes.add(
                    LlmOpinion(
                        role = spec.role, modelId = spec.id, modelName = spec.displayName,
                        available = true, text = guarded.text,
                        elapsedMs = run.elapsedMs, tokensPerSec = run.generationTps,
                        warnings = guarded.warnings
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException()
                outcomes.add(
                    LlmOpinion(
                        role = spec.role, modelId = spec.id, modelName = spec.displayName,
                        available = false, error = "推理失败：${e.message ?: "未知错误"}"
                    )
                )
            }
        }
        // 占满三个槽位（若某些档位因为 activeIndexes 缺失）
        if (outcomes.size < 3) {
            for (i in outcomes.size until 3) {
                val spec = ModelCatalog.models[i]
                outcomes.add(LlmOpinion(spec.role, spec.id, spec.displayName, false, error = "未参与"))
            }
        }
        return outcomes.take(3)
    }

    private fun buildFactSheet(
        core: CoreBuild,
        stones: List<Move>,
        cols: Int,
        rows: Int,
        analyzingColor: Int
    ): String {
        val best = core.primary
        val sb = StringBuilder()
        sb.append("棋盘：${cols}列×${rows}行；规则：Freestyle 无禁手；轮到分析方：${GameState.colorName(analyzingColor)}；已录入 ${stones.size} 手。\n")
        sb.append("最近棋子：")
        sb.append(stones.takeLast(10).joinToString("、") { "${GameState.colorName(it.color)} ${com.papergomoku.model.Coord.name(it.x, it.y)}" }.ifEmpty { "空盘" })
        sb.append("\n")
        sb.append("真实引擎结果：\n")
        for (op in core.engineOpinions) {
            sb.append("- ${op.engineName} ${op.engineVersion}（${op.role}）：")
            if (op.available && op.x != null && op.y != null) {
                sb.append("首选 ${op.coord}")
                op.evalText?.let { sb.append("，评分 $it") }
                op.depth?.let { sb.append("，深度 $it") }
                op.nodes?.let { sb.append("，节点 $it") }
                op.speed?.let { sb.append("，速度 $it/s") }
                op.elapsedMs?.let { sb.append("，耗时 ${it}ms") }
                if (op.note.isNotBlank()) sb.append("（${op.note}）")
            } else {
                sb.append("未提供有效落点（${op.note}）")
            }
            sb.append("\n")
        }
        sb.append("候选（仅允许引用这些推荐坐标）：\n")
        for (c in core.candidates) {
            sb.append("${c.rank}. ${c.coord}（来源：${c.sources.joinToString("、")}）：${c.explanation}")
            c.evalText?.let { sb.append("，评分 $it") }
            sb.append("\n")
        }
        sb.append("引擎关系：${core.divergenceNote}\n")
        sb.append("棋型与威胁（确定性扫描）：${core.threatText}\n")
        sb.append("局势：${core.advantageText}\n")
        val wr = core.winRate
        if (wr != null) {
            sb.append("胜率估算：黑方 ${wr.blackLow}%–${wr.blackHigh}%，白方 ${wr.whiteLow}%–${wr.whiteHigh}%（${wr.confidence}，${if (wr.calibrated) "已校准" else "未校准，严禁当作精确值"}）。依据：${wr.basis}\n")
        } else {
            sb.append("胜率：没有可解析的真实引擎评分，不提供百分比。\n")
        }
        return sb.toString()
    }

    private fun buildPrimaryPrompt(facts: String): String =
        "请根据下列结构化数据写一段简洁中文分析（100–170字）：先说明当前局势与优势方，再解释第一推荐落点为什么好，最后提醒最关键的危险或不确定性。只允许引用数据中出现的坐标、数字和百分比区间，不得添加新坐标，不得声称精确胜率，不得编造引擎排名。\n\n$facts"

    private fun buildReviewerPrompt(facts: String, primaryText: String): String =
        "你是独立审查模型。请审查下面的引擎事实与主力模型解释，指出过度自信、逻辑矛盾或遗漏的关键威胁；若没有明显问题，就明确说明同意并强调最大风险。只允许引用数据中出现的坐标和百分比区间，不得编造。80–150字。\n\n【引擎事实】\n$facts\n【主力模型解释（可能为空）】\n${primaryText.ifBlank { "（主力模型未生成）" }}"

    private fun buildSupplementPrompt(facts: String): String =
        "你是补充分析模型。请仅根据下面的结构化事实，从防守、反击或对手弱点角度补充一条与主力不同的简短观察（60–120字）。只允许引用数据中出现的坐标和百分比区间，不得给出新的胜率或引擎数据。\n\n$facts"

    private fun buildAllowedCoords(core: CoreBuild, stones: List<Move>, cols: Int, rows: Int): Set<String> {
        val set = HashSet<String>()
        for (m in stones) set.add(com.papergomoku.model.Coord.name(m.x, m.y))
        for (c in core.candidates) set.add(c.coord)
        Regex("""[A-Z]{1,2}[0-9]{1,2}""").findAll(core.threatText).forEach { set.add(it.value) }
        for (op in core.engineOpinions) {
            if (op.x != null && op.y != null) set.add(com.papergomoku.model.Coord.name(op.x, op.y))
        }
        return set
    }

    private fun buildAllowedMetrics(core: CoreBuild): Set<String> {
        val set = HashSet<String>()
        core.primary.depth?.let { set.add(it.toString()) }
        core.primary.nodes?.let { set.add(it.toString()) }
        core.primary.speed?.let { set.add(it.toString()) }
        for (op in core.engineOpinions) {
            op.depth?.let { set.add(it.toString()) }
            op.nodes?.let { set.add(it.toString()) }
            op.speed?.let { set.add(it.toString()) }
        }
        return set
    }

    private fun validateRecommendation(
        rec: Recommendation, cols: Int, rows: Int, stones: List<Move>, analyzingColor: Int,
        banned: List<Pair<Int, Int>>, label: String
    ) {
        if (rec.color != analyzingColor) throw EngineException("$label 返回的颜色与分析方不一致，已拒绝")
        if (rec.x !in 0 until cols || rec.y !in 0 until rows) {
            throw EngineException("$label 返回实际棋盘范围外坐标（${rec.x},${rec.y}），已拒绝")
        }
        if (stones.any { it.x == rec.x && it.y == rec.y }) {
            throw EngineException("$label 返回已占用坐标（${rec.x},${rec.y}），已拒绝")
        }
        if (banned.any { it.first == rec.x && it.second == rec.y }) {
            throw EngineException("$label 返回被禁用坐标（${rec.x},${rec.y}），已拒绝")
        }
    }

    companion object {
        const val RAPFI_ID = "rapfi"
        const val PENTAZEN_ID = "pentazen"
        const val BLUPIG_ID = "blupig"

        fun create(context: Context): ProAnalysisOrchestrator {
            val rapfi = RapfiEngine(context)
            val pentazen = PentaZenGroup(context)
            val blupig = BlupigEngine(context)
            val slots = listOf(
                VerifierSlot(
                    id = PENTAZEN_ID, name = PentaZenEngine.ENGINE_NAME,
                    version = "0.4.18 · 15×15", role = "独立验证引擎",
                    engine = pentazen,
                    compatibility = { c, r, s, a -> pentazen.compatibility(c, r, s, a) }
                ),
                VerifierSlot(
                    id = BLUPIG_ID, name = BlupigEngine.ENGINE_NAME,
                    version = "gomoku-git · 15–20路", role = "补充分析引擎",
                    engine = blupig,
                    compatibility = { c, r, _, _ -> blupig.compatibility(c, r) }
                )
            )
            return ProAnalysisOrchestrator(context, rapfi, slots)
        }

        fun rapfiCompatibilityNote(cols: Int, rows: Int): String =
            if (cols <= RapfiPlanner.MAX_ENGINE_SIDE && rows <= RapfiPlanner.MAX_ENGINE_SIDE) {
                "5–40 全尺寸支持；当前为整盘承载（${kotlin.math.max(cols, rows)}×${kotlin.math.max(cols, rows)}，填充格封禁）"
            } else {
                "5–40 全尺寸支持；当前为最多 4 个 22×22 重叠窗口分段近似（非整盘精确）"
            }
    }
}