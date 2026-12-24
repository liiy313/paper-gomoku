package com.papergomoku.v3.liquid

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * ColorOS 17 / HyperOS 的 BackEvent.progress 会被系统强烈加速（甚至手指不动时继续增长），
 * 直接用 progress 会导致页面“猛窜”。正式工程沿用 lab v0.6.4 已验证的视觉驱动：
 * 用真实 BackEvent.touchX 的位移量做线性映射，前 30% 屏幕宽度的滑动即可预览完整离场。
 */
internal const val PREVIEW_TRAVEL_FRACTION = 0.30f

internal fun linearFingerBackProgress(
    dragStartTouchX: Float,
    touchX: Float,
    swipeEdge: Int,
    previewTravelPx: Float,
): Float {
    if (!dragStartTouchX.isFinite() || !touchX.isFinite()) return 0f
    if (!previewTravelPx.isFinite() || previewTravelPx <= 0f) return 0f
    val outwardPx = if (swipeEdge == BackEvent.EDGE_RIGHT) {
        dragStartTouchX - touchX
    } else {
        touchX - dragStartTouchX
    }
    return (outwardPx / previewTravelPx).coerceIn(0f, 1f)
}

internal fun commitSlideDurationMillis(progress: Float): Int {
    val remaining = 1f - progress.coerceIn(0f, 1f)
    return (120f + 160f * remaining).toInt().coerceIn(120, 280)
}

/** 正式工程统一返回栈中的目标类型。一次手势只解析一个目标，由同一个状态机驱动。 */
enum class ShellBackKind {
    SHEET,
    MENU,
    SETTINGS_SUBPAGE,
    TAB,
    CHAT,
}

/**
 * Shell 级唯一的预测性返回状态机：
 * - Android 14+ 系统 OnBackAnimationCallback 的 BackEvent.touchX 线性驱动 progress
 * - 应用内拖动/点击关闭/返回按钮也走同一个 progress（runProgrammatic）
 * - 取消用弹簧从当前进度回到 0；提交按剩余距离从当前进度补到 1 再执行 pop
 * 页面层只读 progress 绘制，不各自持有互相竞争的动画或返回拦截器。
 */
class ShellBackState(private val scope: CoroutineScope) {
    val progress = Animatable(0f)
    var activeKind by mutableStateOf<ShellBackKind?>(null)
        private set
    var swipeSign by mutableFloatStateOf(1f)
        private set
    private var pendingAction: (() -> Unit)? = null
    private var committed = false
    private var dragStartTouchX = 0f
    private var dragEdge = BackEvent.EDGE_LEFT
    private var previewTravelPx = 1f
    private var animationJob: Job? = null

    fun onStarted(
        edge: Int,
        touchX: Float,
        kind: ShellBackKind,
        action: () -> Unit,
        previewTravel: Float,
    ) {
        animationJob?.cancel()
        committed = false
        activeKind = kind
        pendingAction = action
        dragEdge = edge
        dragStartTouchX = touchX
        swipeSign = if (edge == BackEvent.EDGE_RIGHT) -1f else 1f
        previewTravelPx = previewTravel.coerceAtLeast(1f)
        animationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            progress.snapTo(0f)
        }
    }

    fun onProgressed(edge: Int, progressValue: Float, touchX: Float) {
        if (committed) return
        if (edge != dragEdge) {
            dragEdge = edge
            dragStartTouchX = touchX
        }
        swipeSign = if (edge == BackEvent.EDGE_RIGHT) -1f else 1f
        // progressValue 保留给日志/诊断；视觉严格由真实 touchX 线性决定。
        val p = linearFingerBackProgress(dragStartTouchX, touchX, dragEdge, previewTravelPx)
        animationJob?.cancel()
        animationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            progress.snapTo(p)
        }
    }

    fun onCommitted() {
        if (committed) return
        committed = true
        val action = pendingAction
        animationJob?.cancel()
        animationJob = scope.launch {
            if (progress.value < 0.999f) {
                progress.animateTo(
                    1f,
                    tween(
                        durationMillis = commitSlideDurationMillis(progress.value),
                        easing = FastOutSlowInEasing,
                    )
                )
            } else {
                progress.snapTo(1f)
            }
            finish(action)
        }
    }

    fun onCancelled() {
        if (committed) return
        val id = activeKind
        animationJob?.cancel()
        animationJob = scope.launch {
            progress.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 480f))
            if (activeKind == id && !committed) {
                activeKind = null
                pendingAction = null
            }
        }
    }

    /** 应用内点击（关闭按钮/遮罩/返回键）与系统手势提交共用同一条离场动画。 */
    fun runProgrammatic(kind: ShellBackKind, action: () -> Unit) {
        if (committed) return
        committed = true
        activeKind = kind
        pendingAction = action
        animationJob?.cancel()
        animationJob = scope.launch {
            if (progress.value < 0.999f) {
                progress.animateTo(
                    1f,
                    tween(
                        durationMillis = commitSlideDurationMillis(progress.value),
                        easing = FastOutSlowInEasing,
                    )
                )
            } else {
                progress.snapTo(1f)
            }
            finish(action)
        }
    }

    private suspend fun finish(action: (() -> Unit)?) {
        action?.invoke()
        pendingAction = null
        // 先把 activeKind/progress 保留在“已完全滑出”的状态，至少让 Compose 完整跑过两帧，
        // 等目标页面/弹层真正离开 composition 后再归零。否则 AnimatedVisibility 的退场帧
        // 会读到 currentFor=0，把已经滑出屏幕的页面弹回原位闪一帧。
        repeat(2) { withFrameNanos { } }
        activeKind = null
        committed = false
        progress.snapTo(0f)
    }

    /** 新弹层/菜单显示时清掉上一轮动画残留；正在提交或系统手势中不打断。 */
    fun resetIfIdle() {
        if (committed) return
        animationJob?.cancel()
        activeKind = null
        pendingAction = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(0f) }
    }

    fun currentFor(kind: ShellBackKind): Float =
        if (activeKind == kind) progress.value.coerceIn(0f, 1f) else 0f
}

/** 子页面的内部返回登记中心（目前用于设置页的 9 个二级页）。 */
class ShellBackRegistry {
    private var owner: Any? = null
    var subpageBack: (() -> Unit)? by mutableStateOf(null)
        private set

    fun register(owner: Any, onBack: () -> Unit) {
        this.owner = owner
        subpageBack = onBack
    }

    fun unregister(owner: Any) {
        if (this.owner === owner) {
            this.owner = null
            subpageBack = null
        }
    }
}

val LocalShellBackState = staticCompositionLocalOf<ShellBackState?> { null }
val LocalShellBackRegistry = staticCompositionLocalOf<ShellBackRegistry?> { null }

@Composable
fun RegisterShellSubpageBack(onBack: () -> Unit) {
    val registry = LocalShellBackRegistry.current ?: return
    val latestOnBack by rememberUpdatedState(onBack)
    val owner = androidx.compose.runtime.remember { Any() }
    DisposableEffect(registry, owner) {
        registry.register(owner) { latestOnBack() }
        onDispose { registry.unregister(owner) }
    }
}

/**
 * 真实 Android 系统返回回调：Android 14+ 用 OnBackAnimationCallback 收到系统 BackEvent；
 * 同时保留 OnBackPressedDispatcher 回调，供应用内按钮、无障碍、Robolectric 测试或旧系统走同一提交路径。
 * Android 14+ 系统手势只触发平台回调，不会重复触发 dispatcher。
 */
@Composable
fun SystemPredictiveBackHandler(
    enabled: Boolean,
    onStarted: (swipeEdge: Int, progress: Float, touchX: Float) -> Unit,
    onProgressed: (swipeEdge: Int, progress: Float, touchX: Float) -> Unit,
    onCommitted: () -> Unit,
    onCancelled: () -> Unit,
) {
    val context = LocalContext.current
    val activity = androidx.compose.runtime.remember(context) { context.findActivity() }
    val backPressedDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val currentOnStarted by rememberUpdatedState(onStarted)
    val currentOnProgressed by rememberUpdatedState(onProgressed)
    val currentOnCommitted by rememberUpdatedState(onCommitted)
    val currentOnCancelled by rememberUpdatedState(onCancelled)
    val traceDir = androidx.compose.runtime.remember(context) { context.applicationContext.filesDir }
    val debugTrace = androidx.compose.runtime.remember(context) {
        val appInfo = context.applicationContext.applicationInfo
        (appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    DisposableEffect(enabled, activity, backPressedDispatcher) {
        if (!enabled) return@DisposableEffect onDispose { }

        fun trace(msg: String) {
            if (!debugTrace) return
            Log.i("LiquidBack", msg)
            runCatching {
                File(traceDir, "back-events.log").appendText("${System.currentTimeMillis()} $msg\n")
            }
        }

        val dispatcherFallback = backPressedDispatcher?.let { dispatcher ->
            val callback = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    trace("dispatcherFallback")
                    // 系统旧版本/无障碍/按键等非手势入口没有 BackEvent.start：
                    // 从 0 进度开始同一状态机，再提交离场，避免 pendingAction 为空导致无响应。
                    currentOnStarted(BackEvent.EDGE_LEFT, 0f, 0f)
                    currentOnCommitted()
                }
            }
            dispatcher.addCallback(callback)
            callback
        }

        val platformUnregister: (() -> Unit)? = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && activity != null -> {
                val callback = object : OnBackAnimationCallback {
                    override fun onBackStarted(backEvent: BackEvent) {
                        trace("onBackStarted progress=${backEvent.progress} edge=${backEvent.swipeEdge} touchX=${backEvent.touchX} touchY=${backEvent.touchY}")
                        currentOnStarted(backEvent.swipeEdge, backEvent.progress, backEvent.touchX)
                    }

                    override fun onBackProgressed(backEvent: BackEvent) {
                        trace("onBackProgressed progress=${backEvent.progress} edge=${backEvent.swipeEdge} touchX=${backEvent.touchX} touchY=${backEvent.touchY}")
                        currentOnProgressed(backEvent.swipeEdge, backEvent.progress, backEvent.touchX)
                    }

                    override fun onBackInvoked() {
                        trace("onBackInvoked")
                        currentOnCommitted()
                    }

                    override fun onBackCancelled() {
                        trace("onBackCancelled")
                        currentOnCancelled()
                    }
                }
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback
                )
                val unregister: () -> Unit = {
                    activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
                }
                unregister
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activity != null -> {
                val callback = OnBackInvokedCallback {
                    currentOnStarted(BackEvent.EDGE_LEFT, 0f, 0f)
                    currentOnCommitted()
                }
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback
                )
                val unregister: () -> Unit = {
                    activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
                }
                unregister
            }

            else -> null
        }

        onDispose {
            platformUnregister?.invoke()
            dispatcherFallback?.remove()
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}