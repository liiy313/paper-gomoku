package com.papergomoku.v3.pages

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.llm.ModelDownloadManager
import com.papergomoku.llm.ModelStatus
import com.papergomoku.v3.components.PageScaffold
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSecondaryButton
import com.papergomoku.v3.components.PaperSectionHeader
import com.papergomoku.v3.components.PaperSegmentedControl
import com.papergomoku.v3.components.PaperStatusPill
import com.papergomoku.v3.components.PaperStatusTone
import com.papergomoku.v3.models.ModelCardState
import com.papergomoku.v3.models.ModelMessageSeverity
import com.papergomoku.v3.models.ModelsController
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperTheme
import java.util.Locale

private data class EngineCardInfo(
    val name: String,
    val role: String,
    val capability: String,
)

private val engineCards = listOf(
    EngineCardInfo(
        name = "Rapfi",
        role = "主力引擎",
        capability = "5–40 任意矩形 · 最多 4 个 22×22 窗口分段近似，随 APK 提供。",
    ),
    EngineCardInfo(
        name = "PentaZen",
        role = "验证引擎",
        capability = "仅 15×15 · 用于交叉验证与引擎分歧检查，随 APK 提供。",
    ),
    EngineCardInfo(
        name = "blupig",
        role = "验证引擎",
        capability = "15–20 正方形 · 轻量交叉验证引擎，随 APK 提供。",
    ),
)

@Composable
fun ModelsPage(
    controller: ModelsController,
    onOpenActions: (String) -> Unit,
) {
    val colors = PaperTheme.colors
    var segment by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { controller.refresh() }
    val totalGb = String.format(Locale.US, "%.1f", ModelCatalog.totalBytes / 1024.0 / 1024.0 / 1024.0)

    PageScaffold {
        PageHeader(
            title = "模型",
            subtitle = "本地下载、校验与推理",
            trailing = {
                PaperStatusPill(
                    "${controller.ui.installedCount}/3 已安装",
                    if (controller.ui.installedCount == 3) PaperStatusTone.SUCCESS else PaperStatusTone.NEUTRAL,
                )
            },
        )
        Spacer(Modifier.height(16.dp))

        PaperSegmentedControl(
            options = listOf("语言模型", "棋力引擎"),
            selectedIndex = segment,
            onSelect = { segment = it },
        )
        Spacer(Modifier.height(12.dp))

        if (segment == 0) {
            LanguageModelsContent(
                controller = controller,
                totalGb = totalGb,
                onOpenActions = onOpenActions,
            )
        } else {
            EnginesContent()
        }
    }
}

@Composable
private fun LanguageModelsContent(
    controller: ModelsController,
    totalGb: String,
    onOpenActions: (String) -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui

    if (ui.noticeText != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.accentSoft, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Text(
                text = ui.noticeText,
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.onAccentSoft,
            )
        }
        Spacer(Modifier.height(10.dp))
    }

    CollaborationCard(controller)

    Spacer(Modifier.height(14.dp))
    PaperSectionHeader(
        title = "本地模型",
        supporting = "3 个模型 · 合计约 $totalGb GB",
    )
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ui.models.forEach { state ->
            ModelCard(
                state = state,
                onPrimary = {
                    when {
                        state.downloading -> controller.pauseDownload(state.spec.id)
                        state.status == ModelStatus.READY ->
                            if (state.loaded || state.loadBusy || state.benchmarkBusy) controller.unload(state.spec.id)
                            else controller.loadVerify(state.spec.id)
                        else -> controller.download(state.spec.id)
                    }
                },
                onCancelDownload = { controller.cancelDownload(state.spec.id) },
                onMore = { onOpenActions(state.spec.id) },
            )
        }
    }
}

@Composable
private fun CollaborationCard(controller: ModelsController) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    val installed = ui.models.filter { it.status == ModelStatus.READY }.map { it.spec }
    val qwenInstalled = installed.any { it.id == ModelCatalog.QWEN_ID }
    val deepseekInstalled = installed.any { it.id == ModelCatalog.DEEPSEEK_ID }
    val minicpmInstalled = installed.any { it.id == ModelCatalog.MINICPM_ID }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(14.dp),
    ) {
        Text(
            text = "协作分工",
            style = PaperTheme.type.section,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "问棋使用选中模型；分析按当前档位调度",
            style = PaperTheme.type.caption,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(8.dp))
        CollaboratorRow("Qwen", "对话 · 教练 · 主解释", qwenInstalled)
        CollaboratorRow("DeepSeek", "独立审查", deepseekInstalled)
        CollaboratorRow("MiniCPM", "防守与反击补充", minicpmInstalled)
        if (ui.resultParticipants.isNotEmpty() && ui.resultSummary.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
            Spacer(Modifier.height(8.dp))
            Text(
                text = ui.resultSummary,
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.success,
            )
        }
    }
}

@Composable
private fun CollaboratorRow(role: String, detail: String, installed: Boolean?) {
    val colors = PaperTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = role,
            style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = detail,
            style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (installed != null) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (installed) "已装" else "未装",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium, fontSize = 11.sp),
                color = if (installed) colors.success else colors.textTertiary,
            )
        }
    }
}

private fun installedCountTone(count: Int): PaperStatusTone = when (count) {
    3 -> PaperStatusTone.SUCCESS
    0 -> PaperStatusTone.NEUTRAL
    else -> PaperStatusTone.ACCENT
}

@Composable
private fun MiniStatePill(text: String, tone: PaperStatusTone) {
    PaperStatusPill(text = text, tone = tone)
}

@Composable
private fun ModelCard(
    state: ModelCardState,
    onPrimary: () -> Unit,
    onCancelDownload: () -> Unit,
    onMore: () -> Unit,
) {
    val colors = PaperTheme.colors
    val spec = state.spec
    var detailsExpanded by rememberSaveable(spec.id) { mutableStateOf(false) }
    val activeProcess = state.loaded || state.loadBusy || state.benchmarkBusy
    val (pillText, pillTone) = when {
        state.downloading -> "下载中 ${state.progress?.percent ?: 0}%" to PaperStatusTone.ACCENT
        !state.downloading && state.messageSeverity == ModelMessageSeverity.DANGER -> "下载失败" to PaperStatusTone.DANGER
        state.status == ModelStatus.READY && state.verified == false -> "校验失败" to PaperStatusTone.DANGER
        state.status == ModelStatus.READY -> "已校验" to PaperStatusTone.SUCCESS
        state.status == ModelStatus.PARTIAL -> "已暂停" to PaperStatusTone.WARNING
        state.status == ModelStatus.CORRUPT -> "校验失败" to PaperStatusTone.DANGER
        else -> "未下载" to PaperStatusTone.NEUTRAL
    }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = spec.displayName,
                    style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${spec.role} · ${ModelDownloadManager.formatMb(spec.sizeBytes)} · ${spec.quant}",
                    style = PaperTheme.type.caption,
                    color = colors.textSecondary,
                    maxLines = 2,
                )
            }
            Spacer(Modifier.width(8.dp))
            PaperStatusPill(pillText, pillTone)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = buildString {
                append(if (state.status == ModelStatus.READY) "已安装" else "未安装")
                append(" · ")
                append(if (state.loaded) "已加载" else "未加载")
                if (state.inferencing) append(" · 推理中")
            },
            style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
            color = if (state.inferencing) colors.warning else colors.textSecondary,
            maxLines = 1,
        )

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 38.dp)
                .clip(PaperRadii.pill)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = { detailsExpanded = !detailsExpanded },
                )
                .semantics { contentDescription = "${spec.displayName} 技术详情" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (detailsExpanded) "收起技术详情" else "运行与技术详情",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accent,
                modifier = Modifier.weight(1f),
            )
            PaperIcon(
                PaperIconKind.CHEVRON_DOWN,
                Modifier.size(13.dp),
                tint = colors.accent,
            )
        }
        if (detailsExpanded) {
            InfoLine("下载状态", downloadStatusText(state))
            InfoLine(
                "文件大小",
                "${ModelDownloadManager.formatMb(state.downloadedBytes)} / ${ModelDownloadManager.formatMb(spec.sizeBytes)}",
            )
        }
        if (state.downloading || state.status == ModelStatus.PARTIAL || state.status == ModelStatus.CORRUPT) {
            val fraction = if (state.totalBytes > 0) (state.downloadedBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f) else 0f
            Spacer(Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .background(colors.surfaceMuted, RoundedCornerShape(50)),
            ) {
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(6.dp)
                            .background(if (state.status == ModelStatus.CORRUPT) colors.danger else colors.accent, RoundedCornerShape(50)),
                    )
                }
            }
            if (state.downloading && state.progress != null) {
                val p = state.progress
                val extra = buildString {
                    if (p.speedBytesPerSec > 0) append(" · ${ModelDownloadManager.formatMb(p.speedBytesPerSec)}/s")
                    if (p.etaSeconds > 0) append(" · 约剩 ${p.etaSeconds}s")
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${p.percent}% · ${ModelDownloadManager.formatMb(p.downloaded)} / ${ModelDownloadManager.formatMb(p.total)}$extra",
                    style = PaperTheme.type.caption.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
        }
        if (detailsExpanded) {
            InfoLine("SHA-256", shaStatusText(state))
            InfoLine("加载状态", loadStatusText(state))
            state.peakRssMb?.let { rss ->
                InfoLine("内存占用", "峰值 RSS ${rss} MB（真实 /proc 进程统计）")
            }
            InfoLine(
                label = "当前推理",
                value = when {
                    state.inferencing -> "正在参与推理（llama-cli 进程活跃）"
                    state.loadBusy || state.benchmarkBusy -> "正在加载 / 启动推理进程…"
                    else -> "未在推理"
                },
                valueColor = if (state.inferencing) colors.warning else colors.textPrimary,
            )
            InfoLine(
                label = "本次分析",
                value = state.participation?.text ?: "尚无真实分析结果",
                valueColor = if (state.participation?.participated == true) colors.success else colors.textSecondary,
            )
        }

        val notes = buildList {
            if (state.message.isNotBlank() && (detailsExpanded || state.messageSeverity == ModelMessageSeverity.DANGER || state.messageSeverity == ModelMessageSeverity.WARNING)) {
                add(state.message to severityColor(state.messageSeverity))
            }
            if (state.verifyNote.isNotBlank() && (detailsExpanded || state.verified == false)) {
                add(state.verifyNote to if (state.verified == false) colors.danger else colors.textSecondary)
            }
            if (detailsExpanded) {
                if (state.loadNote.isNotBlank()) add(state.loadNote to colors.textSecondary)
                if (state.benchmarkNote.isNotBlank()) add(state.benchmarkNote to colors.textSecondary)
                if (state.benchmarkNote.isBlank() && state.benchmark != null) add("最近实测：${state.benchmark.summaryLine()}" to colors.textSecondary)
            }
        }
        if (notes.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            notes.forEach { (line, color) ->
                Text(
                    text = line,
                    style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                    color = color,
                )
                Spacer(Modifier.height(2.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val primaryText = when {
                state.downloading -> "暂停"
                state.status == ModelStatus.READY -> if (activeProcess) "卸载" else "加载验证"
                state.status == ModelStatus.PARTIAL -> "继续下载"
                state.status == ModelStatus.CORRUPT -> "重新下载"
                else -> "下载"
            }
            PaperPrimaryButton(
                text = primaryText,
                onClick = onPrimary,
                modifier = Modifier.weight(1f),
            )
            val secondaryModifier = Modifier
                .weight(0.78f)
                .semantics { contentDescription = "${spec.displayName} 更多操作" }
            if (state.downloading) {
                PaperSecondaryButton(
                    text = "取消下载",
                    onClick = onCancelDownload,
                    modifier = secondaryModifier,
                )
            } else {
                PaperSecondaryButton(
                    text = "更多",
                    onClick = onMore,
                    modifier = secondaryModifier,
                )
            }
        }
    }
}

@Composable
private fun StateChip(text: String, tone: PaperStatusTone) {
    val colors = PaperTheme.colors
    val (bg, fg) = when (tone) {
        PaperStatusTone.SUCCESS -> colors.success.copy(alpha = 0.13f) to colors.success
        PaperStatusTone.ACCENT -> colors.accentSoft to colors.onAccentSoft
        PaperStatusTone.WARNING -> colors.warning.copy(alpha = 0.14f) to colors.warning
        PaperStatusTone.DANGER -> colors.dangerSoft to colors.danger
        PaperStatusTone.NEUTRAL -> colors.surfaceMuted to colors.textSecondary
    }
    Row(
        modifier = Modifier
            .background(bg, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).background(fg, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoLine(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = PaperTheme.colors.textPrimary,
) {
    val colors = PaperTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textTertiary,
            modifier = Modifier.width(62.dp),
        )
        Text(
            text = value,
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun severityColor(severity: ModelMessageSeverity): androidx.compose.ui.graphics.Color {
    val colors = PaperTheme.colors
    return when (severity) {
        ModelMessageSeverity.SUCCESS -> colors.success
        ModelMessageSeverity.WARNING -> colors.warning
        ModelMessageSeverity.DANGER -> colors.danger
        ModelMessageSeverity.INFO -> colors.accent
        ModelMessageSeverity.NEUTRAL -> colors.textSecondary
    }
}

private fun downloadStatusText(state: ModelCardState): String = when {
    state.downloading -> "下载中"
    state.status == ModelStatus.READY -> "已下载，可离线使用"
    state.status == ModelStatus.PARTIAL -> "未下载完成（断点可续传）"
    state.status == ModelStatus.CORRUPT -> "已下载，但校验失败"
    else -> "未下载"
}

private fun shaStatusText(state: ModelCardState): String = when {
    state.verifyBusy -> "正在重新校验 SHA-256…"
    state.verified == true -> "已校验（SHA-256 与版本匹配）"
    state.verified == false -> "校验失败（文件损坏或版本不匹配）"
    state.status == ModelStatus.PARTIAL -> "未校验（下载未完成）"
    else -> "未校验（尚未下载）"
}

private fun loadStatusText(state: ModelCardState): String = when {
    state.inferencing -> "已加载 · 正在推理（llama-cli 进程存活）"
    state.loaded -> "已加载 · 常驻待命（已完成本轮推理）"
    state.loadBusy || state.benchmarkBusy -> "加载中 / 启动推理进程…"
    state.loadRecord != null -> "未加载（上次加载验证 ${state.loadRecord.elapsedMs}ms，进程已释放）"
    else -> "未加载（按需启动 llama-cli）"
}

// ---------------------------------------------------------------- 操作弹层内容

@Composable
fun ModelActionsSheetContent(
    controller: ModelsController,
    specId: String,
    onRequestDelete: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = PaperTheme.colors
    val state = controller.modelState(specId) ?: return
    val spec = state.spec
    val active = state.loaded || state.loadBusy || state.benchmarkBusy
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "${spec.role} · ${spec.family}",
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "文件：${spec.fileName}（${ModelDownloadManager.formatMb(spec.sizeBytes)}）\n量化：${spec.quant} · 许可：${spec.license}\nSHA-256：${spec.sha256}",
            style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
            color = colors.textTertiary,
        )
        if (state.message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(state.message, style = PaperTheme.type.caption.copy(lineHeight = 18.sp), color = severityColor(state.messageSeverity))
        }
        if (state.verifyNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(state.verifyNote, style = PaperTheme.type.caption.copy(lineHeight = 18.sp), color = colors.textSecondary)
        }
        if (state.loadNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(state.loadNote, style = PaperTheme.type.caption.copy(lineHeight = 18.sp), color = colors.textSecondary)
        }
        if (state.benchmarkNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(state.benchmarkNote, style = PaperTheme.type.caption.copy(lineHeight = 18.sp), color = colors.textSecondary)
        }
        Spacer(Modifier.height(12.dp))

        val canVerify = state.status == ModelStatus.READY || state.status == ModelStatus.CORRUPT
        PaperSecondaryButton(
            text = if (state.verifyBusy) "正在校验 SHA-256…" else "重新校验 SHA-256",
            onClick = { controller.verifySha(specId) },
            enabled = canVerify && !state.verifyBusy,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (active) {
            PaperPrimaryButton(
                text = "停止推理并卸载",
                onClick = { controller.unload(specId) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        } else if (state.status == ModelStatus.READY) {
            PaperSecondaryButton(
                text = "加载验证（真实 llama-cli 进程）",
                onClick = { controller.loadVerify(specId) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
        if (state.status == ModelStatus.READY && !active) {
            PaperSecondaryButton(
                text = "小样本实测评分（两道真实题）",
                onClick = { controller.runBenchmark(specId) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            PaperSecondaryButton(
                text = "重新下载 / 更新",
                onClick = { controller.download(specId) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
        if (state.downloading || state.status == ModelStatus.PARTIAL || state.status == ModelStatus.NOT_DOWNLOADED) {
            PaperSecondaryButton(
                text = "取消下载并清除缓存",
                onClick = { controller.cancelDownload(specId) },
                enabled = state.downloading || state.status == ModelStatus.PARTIAL,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
        if (state.autoResourceMode) {
            Text(
                text = "自动资源模式：模型就绪且资源允许时按档位自动参与；关闭自动模式后可在此单独启停。",
                style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(8.dp))
        } else {
            PaperSecondaryButton(
                text = if (state.enabled) "停用此模型（手动模式）" else "启用此模型（手动模式）",
                onClick = { controller.toggleEnabled(specId) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
        DangerActionButton(
            text = if (state.status == ModelStatus.READY || state.status == ModelStatus.CORRUPT) "删除模型" else "清除下载缓存",
            onClick = onRequestDelete,
            enabled = !active,
            modifier = Modifier.fillMaxWidth(),
        )
        if (active) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "模型正在加载/推理，需先停止推理并卸载后才能删除。",
                style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
                color = colors.warning,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "说明：加载验证会真实启动 llama-cli 进程并测量耗时与峰值 RSS，结束后自动释放内存；卸载会终止当前加载/实测进程。",
            style = PaperTheme.type.caption.copy(lineHeight = 17.sp),
            color = colors.textTertiary,
        )
    }
}

@Composable
fun ModelDeleteConfirmContent(
    controller: ModelsController,
    specId: String,
    onDone: () -> Unit,
) {
    val colors = PaperTheme.colors
    val state = controller.modelState(specId) ?: return
    val spec = state.spec
    val hasModel = state.status == ModelStatus.READY || state.status == ModelStatus.CORRUPT
    val active = state.loaded || state.loadBusy || state.benchmarkBusy
    val impacts = deletionImpacts(spec.id)
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (hasModel) {
                "将删除 ${spec.displayName}（${ModelDownloadManager.formatMb(spec.sizeBytes)}）、本地校验记录与下载缓存。"
            } else {
                "将清除 ${spec.displayName} 的未完成下载缓存（.part），不会影响其他模型。"
            },
            style = PaperTheme.type.body,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.warning.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column {
                Text(
                    text = "可能影响以下 AI 功能",
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.warning,
                )
                Spacer(Modifier.height(4.dp))
                impacts.forEach { line ->
                    Text(
                        text = "· $line",
                        style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                        color = colors.warning,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "不会删除棋力引擎、棋谱或其他模型；删除后需重新下载并通过 SHA-256 校验才能再次参与分析。",
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.textTertiary,
        )
        if (active) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "当前正在加载/推理：请先返回上一级选择「卸载」停止进程，再删除模型。",
                style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
                color = colors.danger,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PaperSecondaryButton(
                text = "取消",
                onClick = onDone,
                modifier = Modifier.weight(1f),
            )
            DangerActionButton(
                text = "确认删除",
                onClick = {
                    if (controller.deleteModel(specId)) onDone()
                },
                enabled = !active,
                modifier = Modifier.weight(1f),
                primary = true,
            )
        }
    }
}

private fun deletionImpacts(modelId: String): List<String> = when (modelId) {
    ModelCatalog.QWEN_ID -> listOf(
        "AI 教练的本地模型讲解会退回确定性规则化模板",
        "棋局复盘叙述会退回无模型/规则化叙述（Rapfi 逐手评价仍可用）",
        "High / Extra High / Ultra Max 的主力解释将缺失，引擎计算不受影响",
    )
    ModelCatalog.DEEPSEEK_ID -> listOf(
        "Extra High / Ultra Max 的独立审查模型缺失",
        "多引擎结果与主力解释的独立复核/分歧审查不会运行，其余模型不受影响",
    )
    ModelCatalog.MINICPM_ID -> listOf(
        "Extra High / Ultra Max 的补充分析模型缺失",
        "防守 / 反击补充观察不会运行，主力解释与独立审查不受影响",
    )
    else -> listOf("该模型将不再参与任何分析或解释")
}

@Composable
private fun DangerActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val colors = PaperTheme.colors
    val bg = when {
        !enabled -> colors.surfaceMuted
        primary -> colors.danger
        else -> colors.dangerSoft
    }
    val fg = when {
        !enabled -> colors.textTertiary
        primary -> colors.surface
        else -> colors.danger
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(PaperRadii.pill)
            .background(bg, PaperRadii.pill)
            .then(if (enabled && !primary) Modifier.border(1.dp, colors.danger.copy(alpha = 0.22f), PaperRadii.pill) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = PaperTheme.type.button,
            color = fg,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------- 棋力引擎

@Composable
private fun EnginesContent() {
    val colors = PaperTheme.colors
    Text(
        text = "3 个真实棋力引擎 · 原生 arm64-v8a 二进制随 APK 提供",
        style = PaperTheme.type.caption,
        color = colors.textTertiary,
    )
    Spacer(Modifier.height(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        engineCards.forEach { engine ->
            PaperCard(
                modifier = Modifier.fillMaxWidth(),
                shape = PaperRadii.cardSmall,
                padding = PaddingValues(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(colors.accentSoft, RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PaperIcon(PaperIconKind.MODELS, Modifier.size(20.dp), tint = colors.onAccentSoft)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = engine.name,
                                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .background(colors.surfaceMuted, RoundedCornerShape(50))
                                    .border(1.dp, colors.hairline, RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = engine.role,
                                    style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(engine.capability, style = PaperTheme.type.body, color = colors.textSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PaperStatusPill("随 APK 提供", PaperStatusTone.SUCCESS)
                    Spacer(Modifier.weight(1f))
                    Text("GPL / MIT", style = PaperTheme.type.caption, color = colors.textTertiary)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = "三引擎二进制随安装包提供；分析时按档位选择参与引擎，兼容范围之外会跳过并写明原因。",
        style = PaperTheme.type.caption,
        color = colors.textTertiary,
    )
}