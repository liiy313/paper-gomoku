package com.papergomoku.v3.pages

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.engine.ProAnalysisOrchestrator
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState
import com.papergomoku.model.LlmStage
import com.papergomoku.model.Strength
import com.papergomoku.system.SystemMonitor
import com.papergomoku.v3.components.PageScaffold
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperNavigationRow
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.components.PaperSecondaryButton
import com.papergomoku.v3.components.PaperSectionHeader
import com.papergomoku.v3.components.PaperSegmentedControl
import com.papergomoku.v3.components.PaperStatusPill
import com.papergomoku.v3.components.PaperStatusTone
import com.papergomoku.v3.glass.GlassTier
import com.papergomoku.v3.liquid.CodexEffortControl
import com.papergomoku.v3.liquid.LocalShellBackState
import com.papergomoku.v3.liquid.RegisterShellSubpageBack
import com.papergomoku.v3.liquid.ShellBackKind
import com.papergomoku.v3.liquid.codexIndex
import com.papergomoku.v3.liquid.codexIndexToTier
import com.papergomoku.v3.liquid.codexLevelName
import com.papergomoku.v3.liquid.codexTierBudgetText
import com.papergomoku.v3.glass.rememberGlassTier
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.models.ModelsController
import com.papergomoku.v3.settings.SettingsClearKind
import com.papergomoku.v3.settings.SettingsController
import com.papergomoku.v3.settings.SettingsUiState
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.MotionMode
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperSpacing
import com.papergomoku.v3.theme.PaperTheme
import com.papergomoku.v3.theme.PaperThemeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SettingsSection(val title: String, val subtitle: String, val icon: PaperIconKind) {
    HOME("设置", "", PaperIconKind.SETTINGS),
    APPEARANCE("外观与显示", "主题、玻璃材质与动态效果", PaperIconKind.SETTINGS),
    GAME("对局与规则", "棋盘尺寸、模式、强度与固定规则", PaperIconKind.MATCH),
    AI("AI 与分析", "分析档位、分析视角与协作角色", PaperIconKind.ANALYSIS),
    RESOURCES("性能与资源", "系统门控、调度模式与手动开关", PaperIconKind.RESOURCE),
    DATA("数据与隐私", "本地存储、实测记录与安全清除", PaperIconKind.SHIELD),
    ABOUT("关于与版本", "版本、开源许可、诊断与更新说明", PaperIconKind.INFO),
    LICENSES("开源许可与第三方组件", "随 APK 提供的真实第三方声明", PaperIconKind.INFO),
}

@Composable
fun SettingsPage(
    controller: SettingsController,
    modelsController: ModelsController,
    matchController: MatchController,
    homeSignal: Int = 0,
    themeMode: PaperThemeMode,
    glassMode: GlassMode,
    motionMode: MotionMode,
    onThemeModeChange: (PaperThemeMode) -> Unit,
    onGlassModeChange: (GlassMode) -> Unit,
    onMotionModeChange: (MotionMode) -> Unit,
    onOpenHelp: () -> Unit,
    onOpenModelsTab: () -> Unit,
    onOpenBoardSize: () -> Unit,
    onRequestConfirm: (SettingsClearKind) -> Unit,
    onOpenPrivacySheet: () -> Unit,
) {
    val ui = controller.ui
    var sectionName by rememberSaveable { mutableStateOf(SettingsSection.HOME.name) }
    val section = SettingsSection.entries.firstOrNull { it.name == sectionName } ?: SettingsSection.HOME
    LaunchedEffect(section) { controller.refresh() }
    LaunchedEffect(homeSignal) {
        if (homeSignal > 0) sectionName = SettingsSection.HOME.name
    }

    fun go(target: SettingsSection) {
        sectionName = target.name
    }

    val backState = LocalShellBackState.current
    val showBackPreview = section != SettingsSection.HOME && backState?.activeKind == ShellBackKind.SETTINGS_SUBPAGE
    val homeContent: @Composable () -> Unit = {
        SettingsHome(
            controller = controller,
            modelsController = modelsController,
            matchController = matchController,
            themeMode = themeMode,
            glassMode = glassMode,
            motionMode = motionMode,
            onOpenHelp = onOpenHelp,
            onNavigate = ::go,
            onOpenModelsTab = onOpenModelsTab,
        )
    }
    Box(Modifier.fillMaxSize()) {
        if (showBackPreview) {
            Box(Modifier.fillMaxSize()) { homeContent() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (showBackPreview) {
                        val p = backState?.currentFor(ShellBackKind.SETTINGS_SUBPAGE) ?: 0f
                        if (p > 0f) {
                            translationX = (backState?.swipeSign ?: 1f) * size.width * p
                            val scale = 1f - 0.03f * p
                            scaleX = scale
                            scaleY = scale
                        }
                    }
                },
        ) {
    when (section) {
        SettingsSection.HOME -> homeContent()

        SettingsSection.APPEARANCE -> AppearanceSection(
            controller = controller,
            themeMode = themeMode,
            glassMode = glassMode,
            motionMode = motionMode,
            onThemeModeChange = onThemeModeChange,
            onGlassModeChange = onGlassModeChange,
            onMotionModeChange = onMotionModeChange,
            onBack = { go(SettingsSection.HOME) },
        )

        SettingsSection.GAME -> GameRulesSection(
            controller = controller,
            matchController = matchController,
            onOpenBoardSize = onOpenBoardSize,
            onRequestConfirm = onRequestConfirm,
            onBack = { go(SettingsSection.HOME) },
        )

        SettingsSection.AI -> AiAnalysisSection(
            controller = controller,
            modelsController = modelsController,
            onOpenModelsTab = onOpenModelsTab,
            onOpenResources = { go(SettingsSection.RESOURCES) },
            onBack = { go(SettingsSection.HOME) },
        )

        SettingsSection.RESOURCES -> ResourcesSection(
            controller = controller,
            onBack = { go(SettingsSection.HOME) },
        )

        SettingsSection.DATA -> DataPrivacySection(
            controller = controller,
            onRequestConfirm = onRequestConfirm,
            onOpenPrivacySheet = onOpenPrivacySheet,
            onBack = { go(SettingsSection.HOME) },
        )

        SettingsSection.ABOUT -> AboutSection(
            controller = controller,
            onOpenLicenses = { go(SettingsSection.LICENSES) },
            onOpenPrivacySheet = onOpenPrivacySheet,
            onBack = { go(SettingsSection.HOME) },
        )

        SettingsSection.LICENSES -> LicensesSection(
            onBack = { go(SettingsSection.ABOUT) },
        )

    }
        }
    }
}

// ---------------------------------------------------------------- 首页

@Composable
private fun SettingsHome(
    controller: SettingsController,
    modelsController: ModelsController,
    matchController: MatchController,
    themeMode: PaperThemeMode,
    glassMode: GlassMode,
    motionMode: MotionMode,
    onOpenHelp: () -> Unit,
    onNavigate: (SettingsSection) -> Unit,
    onOpenModelsTab: () -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    val matchUi = matchController.ui
    val modelsUi = modelsController.ui
    PageScaffold {
        PageHeader(title = "设置", subtitle = "")
        Spacer(Modifier.height(12.dp))
        SettingsNoticeBanner(ui)
        if (ui.noticeText != null) Spacer(Modifier.height(10.dp))

        PaperSectionHeader(title = "通用")
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(0.dp),
        ) {
            SettingsLinkRow(
                title = "外观与显示",
                subtitle = "${themeMode.label} · ${glassMode.label}玻璃 · ${motionMode.label}动效",
                icon = PaperIconKind.SETTINGS,
                onClick = { onNavigate(SettingsSection.APPEARANCE) },
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "对局与规则",
                subtitle = "${matchUi.cols}×${matchUi.rows} · ${if (matchUi.proMode) "专业分析" else "AI 代脑"}",
                icon = PaperIconKind.MATCH,
                onClick = { onNavigate(SettingsSection.GAME) },
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "AI 与分析",
                subtitle = "${ui.tier.label} · 分析${GameState.colorName(ui.analyzeColor)}",
                icon = PaperIconKind.ANALYSIS,
                onClick = { onNavigate(SettingsSection.AI) },
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "性能与资源",
                subtitle = "${if (ui.autoResourceMode) "自动调度" else "手动模式"} · ${ui.suggestedThreads} 线程",
                icon = PaperIconKind.RESOURCE,
                onClick = { onNavigate(SettingsSection.RESOURCES) },
            )
        }
        Spacer(Modifier.height(20.dp))

        PaperSectionHeader(title = "数据与关于")
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(0.dp),
        ) {
            SettingsLinkRow(
                title = "模型管理",
                subtitle = "已安装 ${modelsUi.installedCount}/3 · 已加载 ${modelsUi.loadedCount}",
                icon = PaperIconKind.MODELS,
                onClick = onOpenModelsTab,
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "数据与隐私",
                subtitle = "模型 ${SettingsController.formatBytes(ui.modelBytes)} · 缓存 ${SettingsController.formatBytes(ui.partialBytes + ui.cacheBytes)}",
                icon = PaperIconKind.SHIELD,
                onClick = { onNavigate(SettingsSection.DATA) },
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "对局说明",
                subtitle = "双模式与棋盘操作",
                icon = PaperIconKind.INFO,
                onClick = onOpenHelp,
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "关于与版本",
                subtitle = "${ui.appVersionName} · 本地离线",
                icon = PaperIconKind.INFO,
                onClick = { onNavigate(SettingsSection.ABOUT) },
            )
        }
    }
}

// ---------------------------------------------------------------- 外观与显示

@Composable
private fun AppearanceSection(
    controller: SettingsController,
    themeMode: PaperThemeMode,
    glassMode: GlassMode,
    motionMode: MotionMode,
    onThemeModeChange: (PaperThemeMode) -> Unit,
    onGlassModeChange: (GlassMode) -> Unit,
    onMotionModeChange: (MotionMode) -> Unit,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    val tier = rememberGlassTier(glassMode)
    val tierDesc = when (tier) {
        GlassTier.FULL_REFRACTION -> "当前：Haze Glass Clear · 完整折射 + 模糊 + 边缘高光（API 33+）"
        GlassTier.BLUR_APPROX -> "当前：RenderEffect 模糊 + 色调 + 高光（API 31–32，不宣称实时折射）"
        GlassTier.SOLID_FALLBACK -> if (glassMode == GlassMode.OFF) {
            "当前：已关闭玻璃 · 实体表面 + hairline 描边降级"
        } else {
            "当前：API < 31 · 实体表面降级，不做假模糊"
        }
    }
    SettingsSubpage(
        title = "外观与显示",
        subtitle = "主题、玻璃材质与动态效果",
        controller = controller,
        onBack = onBack,
    ) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            SettingBlock(
                label = "主题",
                hint = "默认浅色；深色使用独立令牌，不是简单反色",
            ) {
                PaperSegmentedControl(
                    options = PaperThemeMode.entries.map { it.label },
                    selectedIndex = themeMode.ordinal,
                    onSelect = { onThemeModeChange(PaperThemeMode.entries[it]) },
                )
            }
            SettingsDivider()
            SettingBlock(
                label = "玻璃材质",
                hint = "仅用于导航栏、弹层、菜单与悬浮操作，不遮挡棋盘",
            ) {
                PaperSegmentedControl(
                    options = GlassMode.entries.map { it.label },
                    selectedIndex = glassMode.ordinal,
                    onSelect = { onGlassModeChange(GlassMode.entries[it]) },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = tierDesc,
                    style = PaperTheme.type.caption,
                    color = colors.textTertiary,
                )
            }
            SettingsDivider()
            SettingBlock(
                label = "动态效果",
                hint = "精简模式取消弹簧与缩放，只保留极短淡入",
            ) {
                PaperSegmentedControl(
                    options = MotionMode.entries.map { it.label },
                    selectedIndex = motionMode.ordinal,
                    onSelect = { onMotionModeChange(MotionMode.entries[it]) },
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        PaperSectionHeader(
            title = "棋盘显示",
            supporting = "沿用 M2 已验证样式，不新增无实际作用的开关",
        )
        Spacer(Modifier.height(8.dp))
        FactCard(
            lines = listOf(
                "现代简约棋盘：无木纹、网格清晰、推荐落点暖杏色，玻璃不遮挡棋盘与落点。",
                "坐标、星位与缩放/拖动视口由对局页按屏幕和棋盘尺寸自动适配；当前没有单独的棋盘配色或坐标显示开关。",
                "系统状态栏/导航栏图标深浅随主题自动切换，也不设独立开关。",
            ),
        )
        Spacer(Modifier.height(14.dp))
        PaperSecondaryButton(
            text = "恢复默认外观",
            onClick = {
                onThemeModeChange(PaperThemeMode.LIGHT)
                onGlassModeChange(GlassMode.FULL)
                onMotionModeChange(MotionMode.SYSTEM)
                controller.notify("已恢复默认外观：浅色 · 完整玻璃 · 动效跟随系统")
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------- 对局与规则

@Composable
private fun GameRulesSection(
    controller: SettingsController,
    matchController: MatchController,
    onOpenBoardSize: () -> Unit,
    onRequestConfirm: (SettingsClearKind) -> Unit,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    val matchUi = matchController.ui
    SettingsSubpage(
        title = "对局与规则",
        subtitle = "棋盘尺寸、模式、强度与固定规则",
        controller = controller,
        onBack = onBack,
    ) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            SettingBlock(
                label = "棋盘尺寸",
                hint = "5–40 任意行列（含矩形）；与当前棋局共用已保存的尺寸",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    PaperStatusPill("${matchUi.cols} 列 × ${matchUi.rows} 行", PaperStatusTone.ACCENT)
                    PaperSecondaryButton(
                        text = "修改尺寸",
                        onClick = onOpenBoardSize,
                    )
                }
            }
            SettingsDivider()
            SettingBlock(
                label = "对局模式",
                hint = "与当前对局共用模式；专业分析保留当前棋子，切回全自动需清空并重新选择执棋方",
            ) {
                PaperSegmentedControl(
                    options = listOf("全自动代脑", "专业分析"),
                    selectedIndex = if (matchUi.proMode) 1 else 0,
                    onSelect = { index ->
                        if (index == 1) {
                            controller.setProModeRequested()
                        } else {
                            controller.requestAutoMode { onRequestConfirm(SettingsClearKind.SWITCH_TO_AUTO) }
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (matchUi.proMode) {
                        "当前：专业分析 · 保留 ${matchUi.stoneCount} 手棋子，分析${GameState.colorName(matchUi.proAnalyzeColor)}"
                    } else {
                        "当前：全自动代脑 · 你只录入对手落子，系统自动处理棋子颜色与 AI 回合"
                    },
                    style = PaperTheme.type.caption,
                    color = colors.textTertiary,
                )
            }
            SettingsDivider()
            SettingBlock(
                label = "AI 强度（统一档位）",
                hint = "已合并到「AI 与分析 → 默认分析档位」；全自动代脑与专业分析共用同一个五档，不再单独维护四档强度",
            ) {
                PaperStatusPill("当前思考档位：${ui.tier.codexLevelName()}", PaperStatusTone.ACCENT)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = codexTierBudgetText(ui.tier),
                    style = PaperTheme.type.caption,
                    color = colors.textTertiary,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        PaperSectionHeader(
            title = "规则与落子方式",
            supporting = "规则固定，不提供没有实际作用的规则开关",
        )
        Spacer(Modifier.height(8.dp))
        FactCard(
            lines = listOf(
                "规则：自由五子棋（Freestyle），无禁手；横、竖、斜任意方向连续 5 子或以上获胜（长连也胜，与 Rapfi INFO rule 0 一致）。",
                "棋盘：5–40 行/列可任意组合并支持矩形；修改尺寸会清空当前棋子，保留模式、强度与执棋方设置。",
                "落子：全自动代脑只录入对手落子并自动换色/AI 应手；专业分析可自由录入黑白并设置分析方与默认录入颜色。",
            ),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "当前保存：${matchUi.cols}×${matchUi.rows} · ${matchUi.stoneCount} 手 · 档位 ${ui.tier.label} · ${if (matchUi.proMode) "专业分析" else "全自动代脑"}",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
    }
}

// ---------------------------------------------------------------- AI 与分析

@Composable
private fun AiAnalysisSection(
    controller: SettingsController,
    modelsController: ModelsController,
    onOpenModelsTab: () -> Unit,
    onOpenResources: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    val modelsUi = modelsController.ui
    SettingsSubpage(
        title = "AI 与分析",
        subtitle = "分析档位、分析视角与协作角色",
        controller = controller,
        onBack = onBack,
    ) {
        PaperSectionHeader(
            title = "默认分析档位",
            supporting = "五档真实改变 Rapfi 时间与深度预算、复核引擎和语言模型参与",
        )
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            CodexEffortControl(
                sliderHeight = 46.dp,
                effortLevel = ui.tier.codexIndex(),
                onEffortChange = { index ->
                    val next = codexIndexToTier(index)
                    if (ui.tier != next) controller.setTier(next)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "当前档位：${ui.tier.codexLevelName()} · ${ui.tier.targetHint}",
                style = PaperTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Text(
                text = codexTierBudgetText(ui.tier),
                style = PaperTheme.type.caption,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(18.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            SettingBlock(
                label = "专业分析方",
                hint = "切换分析方会清空旧候选与复盘，需要重新分析",
            ) {
                PaperSegmentedControl(
                    options = listOf("黑棋", "白棋"),
                    selectedIndex = if (ui.analyzeColor == GameState.WHITE) 1 else 0,
                    onSelect = { index ->
                        controller.setAnalyzeColor(if (index == 0) GameState.BLACK else GameState.WHITE)
                    },
                )
            }
            SettingsDivider()
            SettingBlock(
                label = "专业默认录入颜色",
                hint = "进入专业模式或摆棋时默认录入的棋子颜色",
            ) {
                PaperSegmentedControl(
                    options = listOf("黑棋", "白棋"),
                    selectedIndex = if (ui.entryColor == GameState.WHITE) 1 else 0,
                    onSelect = { index ->
                        controller.setEntryColor(if (index == 0) GameState.BLACK else GameState.WHITE)
                    },
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        PaperSectionHeader(
            title = "多引擎与多模型协作",
            supporting = "按现有代码真实角色展示，不声明未运行的参与",
        )
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            Text("棋力引擎", style = PaperTheme.type.label, color = colors.accent)
            Spacer(Modifier.height(6.dp))
            FactLine("Rapfi 0.44.01 · 主力引擎 · 固定启用（5–40 任意行列，>22 拆分窗口分段近似）")
            FactLine("PentaZen · 独立验证引擎 · 仅 15×15 标准交替；由资源模式与门控决定是否运行")
            FactLine("blupig · 补充分析引擎 · 仅 15–20 正方形；矩形/其他尺寸自动跳过")
            Spacer(Modifier.height(12.dp))
            Text("本地语言模型", style = PaperTheme.type.label, color = colors.accent)
            Spacer(Modifier.height(6.dp))
            FactLine("Qwen2.5-1.5B · 主力对话 / 教练 / 复盘 / High 以上主解释")
            FactLine("DeepSeek-R1-1.5B · 独立审查（Extra High / Ultra Max 启用）")
            FactLine("MiniCPM4-0.5B · 防守 / 反击补充分析（Extra High / Ultra Max 启用）")
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PaperStatusPill("已安装 ${modelsUi.installedCount}/3", if (modelsUi.installedCount > 0) PaperStatusTone.SUCCESS else PaperStatusTone.NEUTRAL)
                PaperStatusPill("已加载 ${modelsUi.loadedCount}", PaperStatusTone.NEUTRAL)
                PaperStatusPill("推理中 ${modelsUi.inferencingCount}", PaperStatusTone.NEUTRAL)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "语言模型只在对应档位、模型已下载校验且资源门控允许时调用；未调用不会显示为已参与。当前环境：${if (ui.autoResourceMode) "自动资源调度" else "手动模式"}。",
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(14.dp))
        PaperNavigationRow(
            title = "资源调度与手动开关",
            subtitle = "自动/手动模式、PentaZen/blupig 与三个模型启停、实时门控",
            icon = PaperIconKind.PLAY,
            onClick = onOpenResources,
        )
        Spacer(Modifier.height(10.dp))
        PaperNavigationRow(
            title = "打开模型管理",
            subtitle = "下载、SHA-256 校验、加载验证与模型协作状态",
            icon = PaperIconKind.MODELS,
            onClick = onOpenModelsTab,
        )
    }
}

private fun tierDescription(tier: AnalysisTier): String {
    val engines = when {
        tier.useThirdEngine -> "三引擎协同"
        tier.useSecondEngine -> "第二引擎复核"
        else -> "Rapfi 单引擎"
    }
    val validation = if (tier.extraValidation) " · 额外验证" else ""
    val llm = when (tier.llmStage) {
        LlmStage.NONE -> " · 不使用语言模型"
        LlmStage.PRIMARY_ONLY -> " · Qwen 主解释"
        LlmStage.ALL -> " · 三模型协同"
    }
    val depth = if (tier.maxDepth >= 99) "自适应" else "≤${tier.maxDepth} 层"
    return "${tier.targetHint} · 主力 ${tier.rapfiPrimaryMs}ms · 深度 $depth · $engines$validation$llm"
}

// ---------------------------------------------------------------- 性能与资源

@Composable
private fun ResourcesSection(
    controller: SettingsController,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    val snap = ui.resourceSnapshot
    SettingsSubpage(
        title = "性能与资源",
        subtitle = "系统门控、调度模式与手动开关",
        controller = controller,
        onBack = onBack,
    ) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            SettingBlock(
                label = "资源调度模式",
                hint = "自动：按内存、电池温度、省电与档位门控；手动：由你单独启停组件",
            ) {
                PaperSegmentedControl(
                    options = listOf("自动资源调度", "手动模式"),
                    selectedIndex = if (ui.autoResourceMode) 0 else 1,
                    onSelect = { controller.setAutoResourceMode(it == 0) },
                )
            }
            SettingsDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "实时资源状态",
                    style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                PaperStatusPill(
                    text = "刷新",
                    tone = PaperStatusTone.ACCENT,
                    onClick = { controller.refresh() },
                )
            }
            Spacer(Modifier.height(8.dp))
            if (snap != null) {
                val temp = snap.batteryTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "未报告"
                val pct = snap.batteryPercent?.let { "$it%" } ?: "—"
                FactLine("可用内存 ${snap.availRamMb}MB / 总内存 ${snap.totalRamMb}MB · CPU ${snap.cpuCores} 核 · 建议并行 ${ui.suggestedThreads} 线程")
                FactLine("电池 $pct · 温度 $temp · ${if (snap.charging) "充电中" else "未充电"} · ${if (snap.powerSave) "省电模式开" else "省电模式关"}")
            } else {
                FactLine("系统资源快照当前不可用；不显示估算数值。")
            }
            Spacer(Modifier.height(6.dp))
            val verifierGate = ui.verifierGate
            val llmGate = ui.llmGate
            FactLine("验证引擎门控：${gateText(verifierGate)}")
            FactLine("语言模型门控（${ui.tier.label}）：${gateText(llmGate)}")
            Spacer(Modifier.height(8.dp))
            Text(
                text = "实时数值来自 ActivityManager / BatteryManager / PowerManager 真实系统 API；并行度由核心数与省电状态自动计算。不存在可编造的 GPU/NPU 开关或独立温度监控设置。",
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(18.dp))
        PaperSectionHeader(
            title = "组件开关",
            supporting = if (ui.autoResourceMode) {
                "自动调度中：由系统门控决定是否运行，切到手动模式可单独启停"
            } else {
                "手动模式：可单独启停；Rapfi 主力固定启用"
            },
        )
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Rapfi 0.44.01 · 主力引擎",
                        style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "固定启用不可关闭；承担全部尺寸的主力计算与分段近似",
                        style = PaperTheme.type.caption,
                        color = colors.textTertiary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                PaperStatusPill("固定启用", PaperStatusTone.NEUTRAL)
            }
            SettingsRowDivider()
            SettingsToggleRow(
                title = "PentaZen · 独立验证",
                subtitle = "仅 15×15 标准交替；矩形或其他尺寸自动跳过",
                checked = ui.verifierStates[ProAnalysisOrchestrator.PENTAZEN_ID] ?: true,
                enabled = !ui.autoResourceMode,
                switchDescription = "开关 PentaZen",
                onCheckedChange = { controller.setVerifierEnabled(ProAnalysisOrchestrator.PENTAZEN_ID, it) },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = "blupig · 补充分析",
                subtitle = "仅 15–20 正方形；矩形或其他尺寸自动跳过",
                checked = ui.verifierStates[ProAnalysisOrchestrator.BLUPIG_ID] ?: true,
                enabled = !ui.autoResourceMode,
                switchDescription = "开关 blupig",
                onCheckedChange = { controller.setVerifierEnabled(ProAnalysisOrchestrator.BLUPIG_ID, it) },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = "Qwen2.5-1.5B · 主力/解释",
                subtitle = "High 以上主解释、AI 教练与复盘叙述",
                checked = ui.modelEnabledStates[ModelCatalog.QWEN_ID] ?: true,
                enabled = !ui.autoResourceMode,
                switchDescription = "开关 Qwen",
                onCheckedChange = { controller.setModelEnabled(ModelCatalog.QWEN_ID, it) },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = "DeepSeek-R1-1.5B · 独立审查",
                subtitle = "Extra High / Ultra Max 独立审查",
                checked = ui.modelEnabledStates[ModelCatalog.DEEPSEEK_ID] ?: true,
                enabled = !ui.autoResourceMode,
                switchDescription = "开关 DeepSeek",
                onCheckedChange = { controller.setModelEnabled(ModelCatalog.DEEPSEEK_ID, it) },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = "MiniCPM4-0.5B · 补充分析",
                subtitle = "Extra High / Ultra Max 防守/反击补充",
                checked = ui.modelEnabledStates[ModelCatalog.MINICPM_ID] ?: true,
                enabled = !ui.autoResourceMode,
                switchDescription = "开关 MiniCPM",
                onCheckedChange = { controller.setModelEnabled(ModelCatalog.MINICPM_ID, it) },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "自动门控阈值（代码固定）：语言模型需可用内存 ≥ ${SystemMonitor.MIN_RAM_FOR_LLM_MB}MB、电池温度 < ${SystemMonitor.MAX_BATTERY_TEMP_FOR_LLM_C.toInt()}°C，省电模式除 Ultra Max 外跳过；验证引擎需可用内存 ≥ ${SystemMonitor.MIN_RAM_FOR_VERIFIERS_MB}MB。手动关闭不会删除模型文件或引擎。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
    }
}

private fun gateText(gate: SystemMonitor.LlmGate?): String = when {
    gate == null -> "未取得系统状态"
    gate.allowed -> "允许"
    else -> "跳过（${gate.reason}）"
}

// ---------------------------------------------------------------- 数据与隐私

@Composable
private fun DataPrivacySection(
    controller: SettingsController,
    onRequestConfirm: (SettingsClearKind) -> Unit,
    onOpenPrivacySheet: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val gamePrecheck = controller.precheckClear(SettingsClearKind.CLEAR_GAME)
    val partialPrecheck = controller.precheckClear(SettingsClearKind.CLEAR_PARTIAL_MODELS)
    val benchPrecheck = controller.precheckClear(SettingsClearKind.CLEAR_BENCHMARKS)
    val cachePrecheck = controller.precheckClear(SettingsClearKind.CLEAR_CACHE)
    SettingsSubpage(
        title = "数据与隐私",
        subtitle = "本地存储、实测记录与安全清除",
        controller = controller,
        onBack = onBack,
    ) {
        PaperSectionHeader(
            title = "本地数据概览",
            supporting = "只展示可核对的真实文件与记录",
        )
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            DataOverviewRow(
                title = "当前保存棋局",
                value = "${ui.savedCols}×${ui.savedRows} · ${ui.savedStones} 手 · ${if (ui.savedProMode) "专业分析" else if (ui.savedMyColor == GameState.BLACK) "AI 执黑" else if (ui.savedMyColor == GameState.WHITE) "AI 执白" else "未选执棋方"}",
                hint = "只保存当前一局，不保留历史对局库",
            )
            DataOverviewRow(
                title = "分析 / 教练 / 复盘会话",
                value = if (SettingsController.hasInMemoryAnalysis()) "内存中有会话 · 退出即释放" else "仅内存 · 当前无结果",
                hint = "不写入磁盘，不会上传，也不会出现在历史记录",
            )
            DataOverviewRow(
                title = "实测记录",
                value = "引擎 ${ui.engineBenchCount} 条 · 语言模型 ${ui.llmBenchCount} 条",
                hint = buildString {
                    if (ui.engineBenchAt > 0L) append("引擎最近：${fmt.format(Date(ui.engineBenchAt))}")
                    if (ui.llmBenchAt > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append("模型最近：${fmt.format(Date(ui.llmBenchAt))}")
                    }
                    if (isEmpty()) append("尚未运行实测")
                },
            )
            SettingsDivider()
            DataOverviewRow(
                title = "语言模型文件",
                value = "${ui.modelReadyCount} 个已校验 · ${SettingsController.formatBytes(ui.modelBytes)}",
                hint = "未完成缓存：${ui.modelPartialCount} 个 · ${SettingsController.formatBytes(ui.partialBytes)}（位于应用私有目录）",
            )
            DataOverviewRow(
                title = "Rapfi 引擎资源",
                value = SettingsController.formatBytes(ui.engineBytes),
                hint = "已安装/内置引擎资源；本页不提供删除已安装引擎的入口",
            )
            DataOverviewRow(
                title = "应用临时缓存",
                value = SettingsController.formatBytes(ui.cacheBytes),
                hint = "cacheDir 中的临时文件（如引擎下载临时压缩包）",
            )
            DataOverviewRow(
                title = "设置偏好",
                value = SettingsController.formatBytes(ui.prefsBytes),
                hint = "本机 SharedPreferences：主题/玻璃/动效、专业设置与当前棋局",
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "删除单个已下载模型请前往「模型」页（逐项二次确认并说明受影响的 AI 功能）；本页不提供一键删除全部模型，避免误删重要文件。",
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(18.dp))
        PaperSectionHeader(
            title = "安全清理",
            supporting = "所有清除均需二次确认，并明确列出影响范围",
        )
        Spacer(Modifier.height(8.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(16.dp),
        ) {
            ClearActionBlock(
                title = "清除当前棋局存档",
                description = if (ui.savedProMode) {
                    "清空当前保存的 ${ui.savedStones} 手棋局与内存分析结果；保留专业模式、分析方与档位"
                } else {
                    "清空当前保存的 ${ui.savedStones} 手棋局并重置 AI 执棋方；保留棋盘尺寸与强度"
                },
                meta = "仅影响 paper_gomoku 当前棋局与执棋方，不影响模型、引擎与设置",
                actionLabel = "清除棋局存档",
                precheckReason = gamePrecheck,
                onClick = { onRequestConfirm(SettingsClearKind.CLEAR_GAME) },
            )
            SettingsDivider()
            ClearActionBlock(
                title = "清除未完成下载缓存",
                description = "只删除 .part 临时文件与未完成下载进度；不会删除已校验模型或 meta 校验记录",
                meta = "${ui.modelPartialCount} 个 · ${SettingsController.formatBytes(ui.partialBytes)}",
                actionLabel = "清除下载缓存",
                precheckReason = partialPrecheck,
                onClick = { onRequestConfirm(SettingsClearKind.CLEAR_PARTIAL_MODELS) },
            )
            SettingsDivider()
            ClearActionBlock(
                title = "清除实测记录",
                description = "清除引擎固定局面与语言模型小样本实测历史；不影响引擎能力、模型与设置",
                meta = "引擎 ${ui.engineBenchCount} 条 · 语言模型 ${ui.llmBenchCount} 条",
                actionLabel = "清除实测历史",
                precheckReason = benchPrecheck,
                onClick = { onRequestConfirm(SettingsClearKind.CLEAR_BENCHMARKS) },
            )
            SettingsDivider()
            ClearActionBlock(
                title = "清除应用临时缓存",
                description = "只删除 cacheDir 临时文件（如引擎下载临时压缩包）；不影响已安装资源与模型",
                meta = SettingsController.formatBytes(ui.cacheBytes),
                actionLabel = "清除临时缓存",
                precheckReason = cachePrecheck,
                onClick = { onRequestConfirm(SettingsClearKind.CLEAR_CACHE) },
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "以上操作不会删除已校验模型文件、Rapfi 引擎资源或当前设置；若对应数据为空或任务进行中，按钮会禁用并说明原因。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(14.dp))
        PaperNavigationRow(
            title = "隐私与许可说明",
            subtitle = "不登录、无广告、不上传棋局 · 开源许可与模型来源",
            icon = PaperIconKind.SHIELD,
            onClick = onOpenPrivacySheet,
        )
    }
}

// ---------------------------------------------------------------- 关于与版本

@Composable
private fun AboutSection(
    controller: SettingsController,
    onOpenLicenses: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    val ui = controller.ui
    SettingsSubpage(
        title = "关于与版本",
        subtitle = "版本、许可、诊断与更新说明",
        controller = controller,
        onBack = onBack,
    ) {
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "纸上五子棋 AI 助手",
                        style = PaperTheme.type.section,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "版本 ${ui.appVersionName} · 版本号 ${ui.appVersionCode}",
                        style = PaperTheme.type.body,
                        color = colors.textSecondary,
                    )
                }
                PaperStatusPill(ui.appVersionName, PaperStatusTone.ACCENT)
            }
            Spacer(Modifier.height(12.dp))
            SettingsDivider()
            DataOverviewRow(title = "应用包名", value = "com.papergomoku")
            DataOverviewRow(
                title = "构建与兼容",
                value = "minSdk 26 · targetSdk 37 · arm64-v8a",
                hint = "原生 Android · 晴纸墨青主题 · 边到边与预测性返回",
            )
            DataOverviewRow(
                title = "运行方式",
                value = "完全本地离线 · 无登录 / 无广告 / 无云端 AI",
                hint = "三引擎与 llama.cpp 子进程均在本机运行；模型不随 APK 内置，需手动下载校验",
            )
        }
        Spacer(Modifier.height(16.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(0.dp),
        ) {
            SettingsLinkRow(
                title = "隐私与许可说明",
                subtitle = "不登录、无广告、不上传棋局 · 开源许可与模型来源摘要",
                icon = PaperIconKind.SHIELD,
                onClick = onOpenPrivacySheet,
            )
            SettingsRowDivider()
            SettingsLinkRow(
                title = "开源许可与第三方组件",
                subtitle = "Rapfi、PentaZen、blupig、llama.cpp、本地模型与 AndroidX",
                icon = PaperIconKind.INFO,
                onClick = onOpenLicenses,
            )
        }
        Spacer(Modifier.height(18.dp))
        PaperSectionHeader(title = "更新说明")
        Spacer(Modifier.height(8.dp))
        FactCard(
            lines = listOf(
                "本应用为本地离线工具，不包含在线更新检查，也不会伪造“最新版本 / 已是最新”状态。",
                "新版本通过手动安装完整 APK 升级；正常覆盖安装会保留已下载模型、当前棋局与已有设置。",
            ),
        )
    }
}

@Composable
private fun LicensesSection(onBack: () -> Unit) {
    val colors = PaperTheme.colors
    val context = LocalContext.current
    val notices = remember {
        runCatching {
            context.assets.open("licenses/THIRD_PARTY_NOTICES.txt").bufferedReader().use { it.readText() }
        }.getOrDefault("未找到随包许可声明文件")
    }
    RegisterShellSubpageBack(onBack = onBack)
    PageScaffold {
        SettingsSubpageHeader(
            title = "开源许可与第三方组件",
            subtitle = "来自 APK assets/licenses 的真实声明",
            onBack = onBack,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaperStatusPill("GPL-3.0", PaperStatusTone.ACCENT)
            PaperStatusPill("MIT", PaperStatusTone.NEUTRAL)
            PaperStatusPill("Apache-2.0", PaperStatusTone.NEUTRAL)
            PaperStatusPill("CC0", PaperStatusTone.NEUTRAL)
        }
        Spacer(Modifier.height(12.dp))
        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PaperRadii.cardSmall,
            padding = PaddingValues(18.dp),
        ) {
            Text(
                text = notices.trim(),
                style = PaperTheme.type.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "完整许可全文（Rapfi-GPL-3.0、PentaZen-MIT、PentaZen-GPL-3.0、blupig-GPL-3.0、llama.cpp-MIT、Apache-2.0、CC0、MODELS-NOTICE）随 APK 的 assets/licenses 提供；应用自身按 GPL-3.0 分发。",
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
    }
}

// ---------------------------------------------------------------- 通用组件

@Composable
private fun SettingsSubpage(
    title: String,
    subtitle: String,
    controller: SettingsController,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    RegisterShellSubpageBack(onBack = onBack)
    val backState = LocalShellBackState.current
    val animatedBack: () -> Unit = {
        if (backState != null) {
            backState.runProgrammatic(ShellBackKind.SETTINGS_SUBPAGE) { onBack() }
        } else {
            onBack()
        }
    }
    PageScaffold {
        SettingsSubpageHeader(title = title, subtitle = subtitle, onBack = animatedBack)
        Spacer(Modifier.height(10.dp))
        val ui = controller.ui
        SettingsNoticeBanner(ui)
        if (ui.noticeText != null) Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun SettingsSubpageHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
) {
    val colors = PaperTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onBack,
                )
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            PaperIcon(
                kind = PaperIconKind.CHEVRON,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = 180f },
                tint = colors.textSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = PaperTheme.type.title,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun SettingsNoticeBanner(ui: SettingsUiState) {
    val text = ui.noticeText ?: return
    val colors = PaperTheme.colors
    val bg = if (ui.noticeIsError) colors.dangerSoft else colors.accentSoft
    val fg = if (ui.noticeIsError) colors.danger else colors.onAccentSoft
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, fg.copy(alpha = 0.18f), shape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Text(
            text = text,
            style = PaperTheme.type.body,
            color = fg,
        )
    }
}

@Composable
private fun SettingsLinkRow(
    title: String,
    subtitle: String,
    icon: PaperIconKind,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(colors.accentSoft, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            PaperIcon(icon, Modifier.size(21.dp), tint = colors.onAccentSoft)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = PaperTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = PaperTheme.type.caption.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        PaperIcon(PaperIconKind.CHEVRON, Modifier.size(18.dp), tint = colors.textTertiary)
    }
}

@Composable
private fun SettingsRowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 68.dp, end = 16.dp)
            .height(1.dp)
            .background(PaperTheme.colors.hairline),
    )
}

@Composable
private fun SettingsDivider() {
    Spacer(Modifier.height(14.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(PaperTheme.colors.hairline),
    )
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun SettingBlock(
    label: String,
    hint: String,
    content: @Composable () -> Unit,
) {
    val colors = PaperTheme.colors
    Text(
        text = label,
        style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textPrimary,
    )
    Spacer(Modifier.height(3.dp))
    Text(
        text = hint,
        style = PaperTheme.type.caption,
        color = colors.textSecondary,
    )
    Spacer(Modifier.height(10.dp))
    content()
}

@Composable
private fun FactCard(lines: List<String>) {
    val colors = PaperTheme.colors
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperRadii.cardSmall,
        padding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            lines.forEach { line ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = "·",
                        style = PaperTheme.type.body,
                        color = colors.accent,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = line,
                        style = PaperTheme.type.body,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun FactLine(text: String) {
    val colors = PaperTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text("·", style = PaperTheme.type.body, color = colors.accent)
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = PaperTheme.type.body,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SettingsChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .background(
                if (selected) colors.accentSoft.copy(alpha = 0.55f) else colors.surface,
                shape,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .semantics { this.selected = selected },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(2.dp, if (selected) colors.accent else colors.textTertiary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(colors.accent, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = PaperTheme.type.bodyLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = if (selected) colors.onAccentSoft else colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = PaperTheme.type.caption,
                color = colors.textSecondary,
            )
        }
        if (selected) {
            Spacer(Modifier.width(6.dp))
            PaperStatusPill("当前", PaperStatusTone.ACCENT)
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    switchDescription: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = PaperTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .alpha(if (enabled) 1f else 0.62f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (enabled) subtitle else "$subtitle · 自动模式由系统门控决定",
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = switchDescriptor(switchDescription) },
        )
    }
}

private fun switchDescriptor(description: String): String = description

@Composable
private fun DataOverviewRow(
    title: String,
    value: String,
    hint: String? = null,
) {
    val colors = PaperTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Text(
            text = title,
            style = PaperTheme.type.label,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = hint,
                style = PaperTheme.type.caption,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun ClearActionBlock(
    title: String,
    description: String,
    meta: String,
    actionLabel: String,
    precheckReason: String?,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = title,
            style = PaperTheme.type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = description,
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = meta,
            style = PaperTheme.type.caption,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SettingsDangerOutlineButton(
                text = actionLabel,
                enabled = precheckReason == null,
                onClick = onClick,
            )
            if (precheckReason != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = precheckReason,
                    style = PaperTheme.type.caption,
                    color = colors.textTertiary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 次级危险操作按钮：danger 描边/浅底，点击后仍必须进入二次确认弹层。 */
@Composable
private fun SettingsDangerOutlineButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = PaperTheme.colors
    val bg = if (enabled) colors.dangerSoft else colors.surfaceMuted
    val fg = if (enabled) colors.danger else colors.textTertiary
    val border = if (enabled) colors.danger.copy(alpha = 0.32f) else colors.hairline
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = PaperSpacing.touchTarget)
            .clip(PaperRadii.pill)
            .background(bg, PaperRadii.pill)
            .border(1.dp, border, PaperRadii.pill)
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
            style = PaperTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
        )
    }
}

@Composable
fun PrivacySheetContent(onOpenManager: () -> Unit) {
    val colors = PaperTheme.colors
    val items = listOf(
        "不登录、无广告、不上传棋局、不调用云端 AI；网络权限仅用于你主动确认的引擎备用资源与模型下载。",
        "本地语言模型下载完成后执行 SHA-256 与字节数校验，失败不会破坏旧可用文件。",
        "开源许可：Rapfi / PentaZen / blupig（GPL-3.0 / MIT）、llama.cpp（MIT）、本地模型（Apache-2.0）。",
        "应用本身按 GPL-3.0 分发；完整许可文本随 APK 的 licenses 资源提供。",
        "模型文件、当前棋局与偏好仅保存在应用私有目录；可在「设置 → 数据与隐私」查看占用并进行带二次确认的安全清理。",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { line ->
            Text(
                text = "· $line",
                style = PaperTheme.type.body,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(4.dp))
        PaperPrimaryButton(
            text = "前往模型与引擎",
            onClick = onOpenManager,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = PaperIconKind.MODELS,
        )
    }
}