package com.papergomoku.v3.pages

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSecondaryButton
import com.papergomoku.v3.settings.SettingsClearKind
import com.papergomoku.v3.settings.SettingsController
import com.papergomoku.v3.settings.SettingsUiState
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme

/** Shell 弹层标题/副标题由真实状态生成，避免写死数量。 */
fun settingsConfirmCopy(kind: SettingsClearKind, ui: SettingsUiState): Pair<String, String> = when (kind) {
    SettingsClearKind.CLEAR_GAME -> kind.title to "将清除当前保存的 ${ui.savedStones} 手棋局"
    SettingsClearKind.CLEAR_PARTIAL_MODELS ->
        kind.title to "${ui.modelPartialCount} 个未完成缓存 · ${SettingsController.formatBytes(ui.partialBytes)}"
    SettingsClearKind.CLEAR_BENCHMARKS ->
        kind.title to "引擎 ${ui.engineBenchCount} 条 · 语言模型 ${ui.llmBenchCount} 条"
    SettingsClearKind.CLEAR_CACHE ->
        kind.title to "临时缓存 ${SettingsController.formatBytes(ui.cacheBytes)}"
    SettingsClearKind.SWITCH_TO_AUTO ->
        kind.title to "将清空当前 ${ui.savedStones} 手棋局并重新选择执棋方"
}

@Composable
fun SettingsConfirmSheetContent(
    kind: SettingsClearKind,
    controller: SettingsController,
    onDone: () -> Unit,
) {
    val ui = controller.ui
    val colors = PaperTheme.colors
    val body: String
    val impact: String
    val confirmLabel: String
    when (kind) {
        SettingsClearKind.CLEAR_GAME -> {
            body = if (ui.savedProMode) {
                "将清空当前保存的 ${ui.savedStones} 手棋局（${ui.savedCols}×${ui.savedRows}），并清除内存中的分析、复盘与教练结果。"
            } else {
                "将清空当前保存的 ${ui.savedStones} 手棋局（${ui.savedCols}×${ui.savedRows}），并重置 AI 执棋方；下次进入对局页需要重新选择 AI 执黑或执白。"
            }
            impact = if (ui.savedProMode) {
                "保留专业分析模式、分析方、档位、棋盘尺寸与所有设置；不会删除模型文件、Rapfi 引擎资源或实测记录。此操作不可撤销。"
            } else {
                "保留棋盘尺寸、AI 强度与所有设置；不会删除模型文件、Rapfi 引擎资源或实测记录。此操作不可撤销。"
            }
            confirmLabel = "确认清除棋局"
        }
        SettingsClearKind.CLEAR_PARTIAL_MODELS -> {
            body = "将删除 ${ui.modelPartialCount} 个未完成下载缓存（约 ${SettingsController.formatBytes(ui.partialBytes)}），只移除 .part 临时文件与未完成进度。"
            impact = "不会删除已校验完成的模型文件、SHA-256 校验记录、棋局、设置、Rapfi 引擎或其他缓存。之后需要重新下载这些未完成模型。"
            confirmLabel = "确认清除下载缓存"
        }
        SettingsClearKind.CLEAR_BENCHMARKS -> {
            body = "将清除引擎固定局面实测记录 ${ui.engineBenchCount} 条与语言模型小样本实测记录 ${ui.llmBenchCount} 条。"
            impact = "不会删除棋力引擎、模型文件、当前棋局、偏好设置或模型校验记录；管理器中历史实测结果将不再显示。"
            confirmLabel = "确认清除实测记录"
        }
        SettingsClearKind.CLEAR_CACHE -> {
            body = "将清除应用临时缓存目录（约 ${SettingsController.formatBytes(ui.cacheBytes)}，例如引擎下载临时压缩包）。"
            impact = "不会删除已安装的 Rapfi 资源、随包引擎、已校验模型文件、设置或当前棋局；不会修改任何下载完成状态。"
            confirmLabel = "确认清除临时缓存"
        }
        SettingsClearKind.SWITCH_TO_AUTO -> {
            body = "全自动代脑需要按黑白交替记录对手落子；切换会清空当前 ${ui.savedStones} 手棋局并重置 AI 执棋方。"
            impact = "保留棋盘尺寸（${ui.savedCols}×${ui.savedRows}）与 AI 强度（${ui.savedStrength.label}）；不会修改引擎、模型文件、实测记录或其他设置。"
            confirmLabel = "清空并切换"
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = body,
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.dangerSoft)
                .border(1.dp, colors.danger.copy(alpha = 0.24f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = impact,
                style = PaperTheme.type.body,
                color = colors.danger,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PaperSecondaryButton(
                text = "取消",
                onClick = onDone,
                modifier = Modifier.weight(1f),
            )
            SettingsDangerActionButton(
                text = confirmLabel,
                onClick = {
                    controller.performClear(kind)
                    onDone()
                },
                modifier = Modifier.weight(1.25f),
            )
        }
    }
}

/** 危险确认按钮：实心 danger 色 + 高对比文字，触控高度 >= 48dp。 */
@Composable
fun SettingsDangerActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = PaperTheme.colors
    val dark = PaperTheme.isDark
    val bg = if (enabled) colors.danger else colors.surfaceMuted
    val fg = when {
        !enabled -> colors.textTertiary
        dark -> Color(0xFF2A0D08)
        else -> Color.White
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = PaperSpacing.touchTarget)
            .clip(PaperRadii.pill)
            .background(bg, PaperRadii.pill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = PaperTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
        )
    }
}