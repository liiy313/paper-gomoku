package com.papergomoku.v3

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.papergomoku.model.AnalysisTier
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.chat.ChatController
import com.papergomoku.v3.components.GlassBottomBar
import com.papergomoku.v3.components.GlassBottomBarSpec
import com.papergomoku.v3.components.GlassTab
import com.papergomoku.v3.components.PaperBottomSheet
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.glass.LocalPaperHazeState
import com.papergomoku.v3.liquid.LocalLiquidBackdrop
import com.papergomoku.v3.liquid.LocalShellBackRegistry
import com.papergomoku.v3.liquid.LocalShellBackState
import com.papergomoku.v3.liquid.PREVIEW_TRAVEL_FRACTION
import com.papergomoku.v3.liquid.ShellBackKind
import com.papergomoku.v3.liquid.ShellBackRegistry
import com.papergomoku.v3.liquid.ShellBackState
import com.papergomoku.v3.liquid.SystemPredictiveBackHandler
import com.papergomoku.v3.liquid.TierPopupWindow
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.models.ModelsController
import com.papergomoku.v3.pages.AnalysisPage
import com.papergomoku.v3.pages.AnalysisTierSheetContent
import com.papergomoku.v3.pages.ChatPage
import com.papergomoku.v3.pages.MatchClearConfirmContent
import com.papergomoku.v3.pages.MatchEngineSheetContent
import com.papergomoku.v3.pages.MatchHelpContent
import com.papergomoku.v3.pages.MatchModeSheetContent
import com.papergomoku.v3.pages.MatchPage
import com.papergomoku.v3.pages.MatchSheet
import com.papergomoku.v3.pages.MatchSideSheetContent
import com.papergomoku.v3.pages.MatchSizeSheetContent
import com.papergomoku.v3.pages.MatchSwitchAutoConfirmContent
import com.papergomoku.v3.pages.ModelActionsSheetContent
import com.papergomoku.v3.pages.ModelDeleteConfirmContent
import com.papergomoku.v3.pages.ModelsPage
import com.papergomoku.v3.pages.PrivacySheetContent
import com.papergomoku.v3.pages.SettingsConfirmSheetContent
import com.papergomoku.v3.pages.SettingsPage
import com.papergomoku.v3.pages.settingsConfirmCopy
import com.papergomoku.v3.settings.SettingsClearKind
import com.papergomoku.v3.settings.SettingsController
import com.papergomoku.v3.theme.GlassMode
import com.papergomoku.v3.theme.MotionMode
import com.papergomoku.v3.theme.PaperGomokuTheme
import com.papergomoku.v3.theme.PaperMotion
import com.papergomoku.v3.theme.PaperTheme
import com.papergomoku.v3.theme.PaperThemeMode
import com.papergomoku.v3.theme.PaperUiPreferences
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

enum class ShellTab(
    val route: String,
    val label: String,
    val icon: PaperIconKind,
) {
    MATCH("match", "对局", PaperIconKind.MATCH),
    ANALYSIS("analysis", "分析", PaperIconKind.ANALYSIS),
    MODELS("models", "模型", PaperIconKind.MODELS),
    SETTINGS("settings", "设置", PaperIconKind.SETTINGS),
}

private enum class ShellSheet {
    BOARD_SIZE,
    SIDE,
    MODE,
    ANALYSIS_TIER,
    CONFIRM_CLEAR,
    CONFIRM_SWITCH_AUTO,
    ENGINE_PREP,
    MODEL_ACTIONS,
    CONFIRM_MODEL_DELETE,
    HELP,
    PRIVACY,
    SETTINGS_BOARD_SIZE,
    SETTINGS_CONFIRM,
}

class ShellActivity : ComponentActivity() {
    private lateinit var matchController: MatchController
    private lateinit var analysisController: AnalysisController
    private lateinit var modelsController: ModelsController
    private lateinit var settingsController: SettingsController
    private lateinit var chatController: ChatController

    internal val matchControllerForTest: MatchController
        get() = matchController

    internal val analysisControllerForTest: AnalysisController
        get() = analysisController

    internal val modelsControllerForTest: ModelsController
        get() = modelsController

    internal val settingsControllerForTest: SettingsController
        get() = settingsController

    internal val chatControllerForTest: ChatController
        get() = chatController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        matchController = MatchController(applicationContext, lifecycleScope)
        analysisController = AnalysisController(applicationContext, lifecycleScope)
        modelsController = ModelsController(applicationContext, lifecycleScope)
        settingsController = SettingsController(
            applicationContext,
            matchController,
            analysisController,
            modelsController,
        )
        chatController = ChatController(applicationContext, lifecycleScope)
        val preferences = PaperUiPreferences(this)
        setContent {
            val initial = remember { preferences.load() }
            var themeMode by remember { mutableStateOf(initial.themeMode) }
            var glassMode by remember { mutableStateOf(initial.glassMode) }
            var motionMode by remember { mutableStateOf(initial.motionMode) }

            PaperGomokuTheme(
                themeMode = themeMode,
                glassMode = glassMode,
                motionMode = motionMode,
            ) {
                val dark = PaperTheme.isDark
                LaunchedEffect(dark) {
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
                ShellRoot(
                    themeMode = themeMode,
                    glassMode = glassMode,
                    motionMode = motionMode,
                    matchController = matchController,
                    analysisController = analysisController,
                    modelsController = modelsController,
                    settingsController = settingsController,
                    chatController = chatController,
                    onThemeModeChange = {
                        themeMode = it
                        preferences.saveTheme(it)
                    },
                    onGlassModeChange = {
                        glassMode = it
                        preferences.saveGlass(it)
                    },
                    onMotionModeChange = {
                        motionMode = it
                        preferences.saveMotion(it)
                    },
                )
            }
        }
        applyColorOsBackProgressCompatibility()
        window.decorView.postDelayed({ applyColorOsBackProgressCompatibility() }, 1200)
    }

    /**
     * ColorOS 17（一加 15 / PLK110）服务端自动给普通应用窗口置 PRIVATE_FLAG_APP_PROGRESS_GENERATION_ALLOWED 0x80，
     * SystemUI 误判为“应用自己生成进度”，跳过 binder onBackProgressed 并期待 DecorView 收原始 MOVE；
     * 但 ColorOS 侧滑识别提前消费了 MOVE，导致 BackEvent 卡在起点。
     * 把窗口 frame 高度设为屏幕高度 - 1px，使 touchableRegion != 全屏，SystemUI 改走已验证的 binder BackMotionEvent 流。
     * HyperOS / AOSP 不触发此分支；不改任何系统设置。
     */
    private fun applyColorOsBackProgressCompatibility() {
        if (Build.VERSION.SDK_INT < 34 || !isColorOs()) return
        runCatching {
            val bounds = windowManager.currentWindowMetrics.bounds
            val targetW = bounds.width()
            val targetH = (bounds.height() - 1).coerceAtLeast(1)
            val attrs = window.attributes
            if (attrs.width == targetW && attrs.height == targetH) {
                Log.i("LiquidBack", "colorOsCompat already ${targetW}x${targetH}")
                return@runCatching
            }
            attrs.width = targetW
            attrs.height = targetH
            window.setAttributes(attrs)
            val decor = window.decorView
            if (decor.parent != null) {
                windowManager.updateViewLayout(decor, attrs)
            }
            Log.i("LiquidBack", "colorOsCompat request=${targetW}x${targetH} display=${bounds.width()}x${bounds.height()}")
        }.onFailure { Log.w("LiquidBack", "colorOsCompat failed", it) }
    }

    private fun isColorOs(): Boolean {
        val vendor = listOf(Build.MANUFACTURER, Build.BRAND).joinToString(" ").lowercase()
        if (vendor.contains("oneplus") || vendor.contains("oppo") || vendor.contains("realme")) return true
        return listOf("ro.build.version.oplusrom", "ro.build.version.oxygenos", "ro.build.oplusrom")
            .any { key ->
                runCatching {
                    val clazz = Class.forName("android.os.SystemProperties")
                    val value = clazz.getMethod("get", String::class.java).invoke(null, key) as? String
                    (value ?: "").isNotBlank()
                }.getOrDefault(false)
            }
    }

    override fun onResume() {
        super.onResume()
        if (!::matchController.isInitialized) return
        matchController.consumePendingFocus()
        if (::modelsController.isInitialized) modelsController.refresh()
        if (::settingsController.isInitialized) settingsController.refresh()
    }

    override fun onPause() {
        super.onPause()
        if (::matchController.isInitialized) matchController.onHostPause()
    }

    override fun onDestroy() {
        if (::matchController.isInitialized) matchController.dispose()
        if (::analysisController.isInitialized) analysisController.dispose()
        if (::modelsController.isInitialized) modelsController.dispose()
        if (::chatController.isInitialized) chatController.dispose()
        super.onDestroy()
    }
}

@Composable
private fun TierPopupEnter(
    tier: AnalysisTier,
    onTierChange: (AnalysisTier) -> Unit,
    onDismiss: () -> Unit,
    reduceMotion: Boolean,
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val duration = if (reduceMotion) PaperMotion.REDUCED_MS else 260
    val scale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.88f,
        animationSpec = tween(duration, easing = FastOutSlowInEasing),
        label = "tierPopupScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (reduceMotion) PaperMotion.REDUCED_MS else 170),
        label = "tierPopupAlpha",
    )
    val translationY by animateFloatAsState(
        targetValue = if (entered) 0f else -28f,
        animationSpec = tween(duration, easing = FastOutSlowInEasing),
        label = "tierPopupY",
    )
    TierPopupWindow(
        tier = tier,
        onTierChange = onTierChange,
        onDismiss = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                transformOrigin = TransformOrigin(1f, 0f)
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                this.translationY = translationY
            },
    )
}

/** 晴纸暖白底 + 极淡墨青/暖杏色晕与纸纹；作为 Backdrop 唯一采样源，不抢内容。 */
@Composable
private fun PaperAtmosphere(dark: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val base = if (dark) ComposeColor(0xFF0F1614) else ComposeColor(0xFFF7F3EA)
        val teal = if (dark) ComposeColor(0xFF6DB8AA) else ComposeColor(0xFF1E5C53)
        val apricot = if (dark) ComposeColor(0xFFE5A26E) else ComposeColor(0xFFC9783D)
        drawRect(base)
        val tealCenter = Offset(size.width * 0.08f, size.height * 0.12f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(teal.copy(alpha = if (dark) 0.10f else 0.075f), ComposeColor.Transparent),
                center = tealCenter,
                radius = size.width * 0.92f,
            ),
            radius = size.width * 0.92f,
            center = tealCenter,
        )
        val apricotCenter = Offset(size.width * 0.95f, size.height * 0.84f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(apricot.copy(alpha = if (dark) 0.10f else 0.11f), ComposeColor.Transparent),
                center = apricotCenter,
                radius = size.width * 0.90f,
            ),
            radius = size.width * 0.90f,
            center = apricotCenter,
        )
        // 极淡纸纹：让悬浮玻璃底栏与弹层有真实的折射/模糊层次，同时保持背景安静。
        val lineColor = if (dark) ComposeColor.White.copy(alpha = 0.028f) else ComposeColor(0xFF1E5C53).copy(alpha = 0.032f)
        val step = 1.dp.toPx()
        for (i in 0..7) {
            val y = size.height * (0.56f + i * 0.062f)
            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = step)
        }
        val dotColor = teal.copy(alpha = if (dark) 0.05f else 0.045f)
        val cols = 5
        for (row in 0..4) {
            for (col in 0..cols) {
                val x = size.width * (0.08f + col * 0.22f)
                val y = size.height * (0.10f + row * 0.20f)
                drawCircle(dotColor, 1.2.dp.toPx(), Offset(x, y))
            }
        }
    }
}

@Composable
fun ShellRoot(
    themeMode: PaperThemeMode,
    glassMode: GlassMode,
    motionMode: MotionMode,
    matchController: MatchController,
    analysisController: AnalysisController,
    modelsController: ModelsController,
    settingsController: SettingsController,
    chatController: ChatController,
    onThemeModeChange: (PaperThemeMode) -> Unit,
    onGlassModeChange: (GlassMode) -> Unit,
    onMotionModeChange: (MotionMode) -> Unit,
) {
    val colors = PaperTheme.colors
    val dark = PaperTheme.isDark
    val reduceMotion = PaperTheme.reduceMotion
    val hazeState = rememberHazeState()
    val backdrop = rememberLayerBackdrop()
    val scope = rememberCoroutineScope()
    val backState = remember { ShellBackState(scope) }
    val backRegistry = remember { ShellBackRegistry() }

    // 全局唯一档位：首页右上角弹窗滑杆、全自动代脑、预算详情、分析页与设置页共享同一个 AnalysisTier。
    val sharedAnalysisTier = settingsController.ui.tier
    val onSharedAnalysisTierChange: (AnalysisTier) -> Unit = { settingsController.setTier(it) }

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val previewTravelPx = with(density) {
        configuration.screenWidthDp.dp.toPx() * PREVIEW_TRAVEL_FRACTION
    }.coerceAtLeast(1f)
    var selectedTabRoute by rememberSaveable { mutableStateOf(ShellTab.MATCH.route) }
    val selectedTab = ShellTab.entries.firstOrNull { it.route == selectedTabRoute } ?: ShellTab.MATCH

    var sheet by remember { mutableStateOf<ShellSheet?>(null) }
    var lastSheet by remember { mutableStateOf<ShellSheet?>(null) }
    var tierWindowOpen by remember { mutableStateOf(false) }
    val tierScrimInteraction = remember { MutableInteractionSource() }
    var chatOpen by rememberSaveable { mutableStateOf(false) }
    var modelActionSpecId by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsConfirmKindName by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsHomeSignal by remember { mutableStateOf(0) }
    var analysisNeedsMatchSync by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(sheet) {
        if (sheet != null) lastSheet = sheet!!
    }

    fun switchTab(target: ShellTab) {
        if (target == selectedTab) return
        chatOpen = false
        sheet = null
        tierWindowOpen = false
        if (target == ShellTab.ANALYSIS) {
            if (analysisNeedsMatchSync || selectedTab == ShellTab.MATCH) {
                matchController.syncStoreForPage()
                analysisController.syncFromMatch()
                analysisNeedsMatchSync = false
            }
        } else if (target == ShellTab.MATCH) {
            analysisNeedsMatchSync = true
        } else if (target == ShellTab.SETTINGS) {
            settingsHomeSignal++
        }
        // 一级 Tab 只有当前页，不建立 NavController 历史栈；系统返回因此不会被导航层弹回对局。
        selectedTabRoute = target.route
    }

    fun openChat() {
        sheet = null
        tierWindowOpen = false
        chatOpen = true
    }

    val closeChat: () -> Unit = {
        backState.runProgrammatic(ShellBackKind.CHAT) { chatOpen = false }
    }

    // 唯一返回目标解析：问棋页 > 弹层 > 设置二级页。
    // 四个一级 Tab 不注册应用内返回回调，让系统直接执行与首页一致的 Back-to-Home 预览/动画。
    val backAction: Pair<ShellBackKind, () -> Unit>? = when {
        chatOpen -> ShellBackKind.CHAT to { chatOpen = false }
        sheet != null -> ShellBackKind.SHEET to { sheet = null }
        tierWindowOpen -> ShellBackKind.SHEET to { tierWindowOpen = false }
        selectedTab == ShellTab.SETTINGS && backRegistry.subpageBack != null -> ShellBackKind.SETTINGS_SUBPAGE to {
            backRegistry.subpageBack?.invoke()
        }
        else -> null
    }
    SystemPredictiveBackHandler(
        enabled = backAction != null,
        onStarted = { edge, _, touchX ->
            backAction?.let { (kind, action) ->
                backState.onStarted(edge, touchX, kind, action, previewTravelPx)
            }
        },
        onProgressed = { edge, progress, touchX ->
            backState.onProgressed(edge, progress, touchX)
        },
        onCommitted = { backState.onCommitted() },
        onCancelled = { backState.onCancelled() },
    )

    val exitMs = if (reduceMotion) 72 else PaperMotion.TAB_FADE_OUT_MS
    val enterSpec = if (reduceMotion) {
        tween<Float>(durationMillis = PaperMotion.REDUCED_MS)
    } else {
        tween<Float>(
            durationMillis = PaperMotion.TAB_FADE_IN_MS,
            delayMillis = PaperMotion.TAB_FADE_IN_DELAY_MS,
            easing = PaperMotion.StandardEase,
        )
    }

    CompositionLocalProvider(
        LocalPaperHazeState provides hazeState,
        LocalLiquidBackdrop provides backdrop,
        LocalShellBackState provides backState,
        LocalShellBackRegistry provides backRegistry,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas),
        ) {
            // 唯一 Backdrop 采样层：暖白纸面与极淡色晕；底栏/弹层用真实玻璃材质折射这一层。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(backdrop)
                    .hazeSource(hazeState),
            ) {
                PaperAtmosphere(dark = dark)
            }

            // 一级页只是无历史栈的内容切换：保留淡入淡出，但不产生可 Pop 的“对局”历史。
            AnimatedContent(
                targetState = selectedTab,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { fadeIn(enterSpec) togetherWith fadeOut(tween(exitMs)) },
                label = "rootTabContent",
            ) { tab ->
                when (tab) {
                    ShellTab.MATCH -> MatchPage(
                        controller = matchController,
                        codexTier = sharedAnalysisTier,
                        onCodexTierChange = onSharedAnalysisTierChange,
                        onOpenChat = { openChat() },
                        onOpenSheet = { which ->
                            sheet = when (which) {
                                MatchSheet.BOARD_SIZE -> ShellSheet.BOARD_SIZE
                                MatchSheet.SIDE -> ShellSheet.SIDE
                            }
                        },
                        onOpenModeSheet = { sheet = ShellSheet.MODE },
                        onOpenTierWindow = {
                            sheet = null
                            tierWindowOpen = true
                        },
                        onOpenClearConfirm = { sheet = ShellSheet.CONFIRM_CLEAR },
                        onOpenEngineSheet = { sheet = ShellSheet.ENGINE_PREP },
                        onOpenAnalysisDetail = { switchTab(ShellTab.ANALYSIS) },
                    )
                    ShellTab.ANALYSIS -> AnalysisPage(
                        controller = analysisController,
                        onOpenTierSheet = { sheet = ShellSheet.ANALYSIS_TIER },
                    )
                    ShellTab.MODELS -> ModelsPage(
                        controller = modelsController,
                        onOpenActions = { id ->
                            modelActionSpecId = id
                            sheet = ShellSheet.MODEL_ACTIONS
                        },
                    )
                    ShellTab.SETTINGS -> SettingsPage(
                        controller = settingsController,
                        modelsController = modelsController,
                        matchController = matchController,
                        homeSignal = settingsHomeSignal,
                        themeMode = themeMode,
                        glassMode = glassMode,
                        motionMode = motionMode,
                        onThemeModeChange = onThemeModeChange,
                        onGlassModeChange = onGlassModeChange,
                        onMotionModeChange = onMotionModeChange,
                        onOpenHelp = { sheet = ShellSheet.HELP },
                        onOpenModelsTab = { switchTab(ShellTab.MODELS) },
                        onOpenBoardSize = { sheet = ShellSheet.SETTINGS_BOARD_SIZE },
                        onRequestConfirm = { kind ->
                            settingsConfirmKindName = kind.name
                            sheet = ShellSheet.SETTINGS_CONFIRM
                        },
                        onOpenPrivacySheet = { sheet = ShellSheet.PRIVACY },
                    )
                }
            }

            if (!chatOpen) {
                GlassBottomBar(
                    tabs = ShellTab.entries.map { GlassTab(label = it.label, icon = it.icon) },
                    selectedIndex = selectedTab.ordinal,
                    onSelect = { index -> switchTab(ShellTab.entries[index]) },
                    hazeState = hazeState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = GlassBottomBarSpec.horizontalMargin)
                        .padding(bottom = GlassBottomBarSpec.bottomMargin)
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .testTag("glass_bottom_bar"),
                )
            }

            // 全屏问棋页：独立于 Tab 导航，隐藏底栏，预测性返回与顶部返回共享 ShellBackState CHAT 层级。
            AnimatedVisibility(
                visible = chatOpen,
                enter = if (reduceMotion) {
                    fadeIn(tween(PaperMotion.REDUCED_MS))
                } else {
                    slideInHorizontally(tween(240)) { it } + fadeIn(tween(180))
                },
                exit = ExitTransition.None,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = backState.currentFor(ShellBackKind.CHAT)
                            if (p > 0f) {
                                translationX = backState.swipeSign * size.width * p
                                val scale = 1f - 0.025f * p
                                scaleX = scale
                                scaleY = scale
                            }
                        },
                ) {
                    ChatPage(
                        controller = chatController,
                        matchController = matchController,
                        analysisController = analysisController,
                        onClose = closeChat,
                        onOpenModels = {
                            chatOpen = false
                            switchTab(ShellTab.MODELS)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // 思考档位选择窗口：从右上角按钮下方线性展开，覆盖在棋盘上方而不是底部弹层。
            AnimatedVisibility(
                visible = tierWindowOpen && !chatOpen && sheet == null,
                enter = if (reduceMotion) {
                    fadeIn(tween(PaperMotion.REDUCED_MS))
                } else {
                    fadeIn(tween(120))
                },
                exit = fadeOut(tween(100)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(ComposeColor(0x33101815))
                            .clickable(
                                interactionSource = tierScrimInteraction,
                                indication = null,
                                onClick = { tierWindowOpen = false },
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(top = 50.dp, start = 16.dp, end = 16.dp),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        TierPopupEnter(
                            tier = sharedAnalysisTier,
                            onTierChange = onSharedAnalysisTierChange,
                            onDismiss = { tierWindowOpen = false },
                            reduceMotion = reduceMotion,
                        )
                    }
                }
            }

            // 底部弹层：真实玻璃表面 + ShellBackState 预测性返回。
            val activeSheet = sheet
            if (activeSheet != null && !chatOpen) {
                val ui = matchController.ui
                val sheetTitle = when (activeSheet) {
                    ShellSheet.BOARD_SIZE -> "棋盘尺寸"
                    ShellSheet.SIDE -> "执棋方"
                    ShellSheet.MODE -> "对局模式"
                    ShellSheet.ANALYSIS_TIER -> "思考档位"
                    ShellSheet.CONFIRM_CLEAR -> "清空棋盘"
                    ShellSheet.CONFIRM_SWITCH_AUTO -> "切回全自动代脑"
                    ShellSheet.ENGINE_PREP -> "准备离线引擎"
                    ShellSheet.MODEL_ACTIONS -> "模型操作"
                    ShellSheet.CONFIRM_MODEL_DELETE -> "删除本地模型"
                    ShellSheet.HELP -> "对局说明"
                    ShellSheet.PRIVACY -> "隐私与许可"
                    ShellSheet.SETTINGS_BOARD_SIZE -> "棋盘尺寸"
                    ShellSheet.SETTINGS_CONFIRM -> {
                        val kind = settingsConfirmKindName?.let { name ->
                            SettingsClearKind.entries.firstOrNull { it.name == name }
                        }
                        kind?.let { settingsConfirmCopy(it, settingsController.ui).first } ?: "确认操作"
                    }
                }
                val sheetSubtitle = when (activeSheet) {
                    ShellSheet.BOARD_SIZE -> "5–40 任意矩形 · 列与行可独立设置"
                    ShellSheet.SIDE -> when {
                        !ui.proMode && ui.stoneCount > 0 -> "选择后将清空当前 ${ui.stoneCount} 手并重新开局"
                        else -> "AI 执黑：自动开局 / 我选首手 · AI 执白：后手"
                    }
                    ShellSheet.MODE -> "全自动代脑 / 专业分析"
                    ShellSheet.ANALYSIS_TIER -> "拖动或点击五档刻度；下方是引擎实际使用的预算"
                    ShellSheet.CONFIRM_CLEAR -> "保留尺寸与分析方设置"
                    ShellSheet.CONFIRM_SWITCH_AUTO -> "需重新选择执棋方"
                    ShellSheet.ENGINE_PREP -> "Rapfi 0.44.01 · 首次下载后离线可用"
                    ShellSheet.MODEL_ACTIONS -> modelActionSpecId?.let { modelsController.spec(it)?.displayName } ?: "本地模型"
                    ShellSheet.CONFIRM_MODEL_DELETE -> "二次确认 · 删除后需重新下载并通过 SHA-256 校验"
                    ShellSheet.HELP -> "双模式 · 棋盘交互 · 离线与事实边界"
                    ShellSheet.PRIVACY -> "本地离线 · 开源许可与数据承诺"
                    ShellSheet.SETTINGS_BOARD_SIZE -> "5–40 任意矩形"
                    ShellSheet.SETTINGS_CONFIRM -> {
                        val kind = settingsConfirmKindName?.let { name ->
                            SettingsClearKind.entries.firstOrNull { it.name == name }
                        }
                        kind?.let { settingsConfirmCopy(it, settingsController.ui).second } ?: "请确认是否继续"
                    }
                }
                PaperBottomSheet(
                    visible = activeSheet != null,
                    onDismiss = { sheet = null },
                    title = sheetTitle,
                    subtitle = sheetSubtitle,
                    hazeState = hazeState,
                ) {
                    when (activeSheet) {
                        ShellSheet.BOARD_SIZE -> MatchSizeSheetContent(
                            controller = matchController,
                            onDone = {
                                sheet = null
                                if (!matchController.ui.proMode && matchController.ui.myColor == 0) {
                                    sheet = ShellSheet.SIDE
                                }
                            },
                        )
                        ShellSheet.SIDE -> MatchSideSheetContent(
                            controller = matchController,
                            onDone = { sheet = null },
                        )
                        ShellSheet.MODE -> MatchModeSheetContent(
                            controller = matchController,
                            onDone = { sheet = null },
                            onRequestSwitchToAuto = {
                                if (matchController.ui.stoneCount == 0) {
                                    matchController.enterAutoMode(clearExisting = false)
                                    sheet = ShellSheet.SIDE
                                } else {
                                    sheet = ShellSheet.CONFIRM_SWITCH_AUTO
                                }
                            },
                        )
                        ShellSheet.ANALYSIS_TIER -> AnalysisTierSheetContent(
                            ui = analysisController.ui,
                            onSelect = { tier -> analysisController.setTier(tier) },
                        )
                        ShellSheet.CONFIRM_CLEAR -> MatchClearConfirmContent(
                            controller = matchController,
                            onDone = { sheet = null },
                        )
                        ShellSheet.CONFIRM_SWITCH_AUTO -> MatchSwitchAutoConfirmContent(
                            controller = matchController,
                            onDone = {
                                matchController.enterAutoMode(clearExisting = true)
                                sheet = ShellSheet.SIDE
                            },
                        )
                        ShellSheet.ENGINE_PREP -> MatchEngineSheetContent(
                            controller = matchController,
                            onOpenModels = {
                                sheet = null
                                switchTab(ShellTab.MODELS)
                            },
                        )
                        ShellSheet.MODEL_ACTIONS -> {
                            val specId = modelActionSpecId
                            if (specId != null) {
                                ModelActionsSheetContent(
                                    controller = modelsController,
                                    specId = specId,
                                    onRequestDelete = { sheet = ShellSheet.CONFIRM_MODEL_DELETE },
                                    onDone = { sheet = null },
                                )
                            }
                        }
                        ShellSheet.CONFIRM_MODEL_DELETE -> {
                            val specId = modelActionSpecId
                            if (specId != null) {
                                ModelDeleteConfirmContent(
                                    controller = modelsController,
                                    specId = specId,
                                    onDone = { sheet = null },
                                )
                            }
                        }
                        ShellSheet.HELP -> MatchHelpContent(
                            onOpenPrivacy = { sheet = ShellSheet.PRIVACY },
                        )
                        ShellSheet.PRIVACY -> PrivacySheetContent(
                            onOpenManager = {
                                sheet = null
                                switchTab(ShellTab.MODELS)
                            },
                        )
                        ShellSheet.SETTINGS_BOARD_SIZE -> MatchSizeSheetContent(
                            controller = matchController,
                            onDone = {
                                sheet = null
                                settingsController.refresh()
                            },
                        )
                        ShellSheet.SETTINGS_CONFIRM -> {
                            val kind = settingsConfirmKindName?.let { name ->
                                SettingsClearKind.entries.firstOrNull { it.name == name }
                            }
                            if (kind != null) {
                                SettingsConfirmSheetContent(
                                    kind = kind,
                                    controller = settingsController,
                                    onDone = {
                                        sheet = null
                                        settingsController.refresh()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
