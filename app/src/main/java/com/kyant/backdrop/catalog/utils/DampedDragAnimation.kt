package com.kyant.backdrop.catalog.utils

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.util.fastFirstOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * 液态控件共用的按压、拖拽与回弹状态机。
 *
 * 手势在 Initial pass 非消费式读取：子项 clickable 可以先/后消费事件，但不会把父级
 * 液态按压误判成拖拽取消。拖拽中位置直接 snapTo 跟手，松手后才用弹簧吸附目标。
 */
class DampedDragAnimation(
    private val animationScope: CoroutineScope,
    val initialValue: Float,
    val valueRange: ClosedRange<Float>,
    val visibilityThreshold: Float,
    val initialScale: Float,
    val pressedScale: Float,
    val onDragStarted: DampedDragAnimation.(position: Offset) -> Unit,
    val onDragStopped: DampedDragAnimation.() -> Unit,
    val onDrag: DampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
    /** 普通开关/滑杆轻点也走 onDragStopped；底栏轻点交给子 Tab clickable，避免双回调。 */
    private val tapTriggersDragStop: Boolean = true,
    /** 大于 0 时，超过该位移才进入拖拽；按压液态效果从 down 起始终有效。 */
    private val dragSlopPx: Float = 0f,
    /** 系统取消/父级取消时只回弹，不误提交一次新选择。 */
    private val onDragCancelled: DampedDragAnimation.() -> Unit = { onDragStopped() },
) {

    private val valueAnimationSpec = spring(1f, 1000f, visibilityThreshold)
    private val velocityAnimationSpec = spring(0.5f, 300f, visibilityThreshold * 10f)
    private val pressProgressAnimationSpec = spring(1f, 1000f, 0.001f)
    private val scaleXAnimationSpec = spring(0.6f, 250f, 0.001f)
    private val scaleYAnimationSpec = spring(0.7f, 250f, 0.001f)

    private val valueAnimation = Animatable(initialValue, visibilityThreshold)
    private val velocityAnimation = Animatable(0f, 5f)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(initialScale, 0.001f)
    private val scaleYAnimation = Animatable(initialScale, 0.001f)
    private val mutatorMutex = MutatorMutex()
    private val velocityTracker = VelocityTracker()

    private var pressJob: Job? = null
    private var releaseJob: Job? = null
    private var valueJob: Job? = null
    private var fingerDown = false
    private var tapTarget: Float? = null

    var isDragging: Boolean = false
        private set

    val value: Float get() = valueAnimation.value
    val progress: Float get() = (value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
    val targetValue: Float get() = tapTarget ?: valueAnimation.targetValue
    val pressProgress: Float get() = pressProgressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value

    val modifier: Modifier = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dragged = false
            var endedNormally = false
            fingerDown = true
            isDragging = false
            tapTarget = null
            press()
            onDragStarted(down.position)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.fastFirstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        endedNormally = true
                        break
                    }
                    val delta = change.position - change.previousPosition
                    if (delta == Offset.Zero) continue
                    if (!dragged && dragSlopPx > 0f) {
                        if ((change.position - down.position).getDistance() <= dragSlopPx) continue
                    }
                    dragged = true
                    isDragging = true
                    tapTarget = null
                    // 不检查 isConsumed：子 clickable 的消费不代表父级液态手势结束。
                    onDrag(size, delta)
                }
            } finally {
                fingerDown = false
                if (endedNormally) {
                    if (dragged || tapTriggersDragStop) onDragStopped()
                } else {
                    tapTarget = null
                    onDragCancelled()
                }
                tapTarget = null
                isDragging = false
                release()
            }
        }
    }

    /** 父层统一处理轻点时，仅记录目标；松手才提交，不在 down 瞬移胶囊。 */
    fun prepareTap(value: Float) {
        if (tapTriggersDragStop) tapTarget = value.coerceIn(valueRange)
    }

    fun press() {
        velocityTracker.resetTracking()
        releaseJob?.cancel()
        pressJob?.cancel()
        pressJob = animationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, scaleYAnimationSpec) }
        }
    }

    fun release() {
        pressJob?.cancel()
        releaseJob?.cancel()
        releaseJob = animationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            // 回弹与位置吸附并行，不再等待位移动画或超时；下一次 press 可立即接管。
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(initialScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(initialScale, scaleYAnimationSpec) }
        }
    }

    /** 外部值同步或拖拽跟手；手指按住时直接跟手，绝不每像素重启一次弹簧。 */
    fun updateValue(value: Float) {
        tapTarget = null
        val target = value.coerceIn(valueRange)
        valueJob?.cancel()
        valueJob = animationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutatorMutex.mutate {
                if (fingerDown || isDragging) {
                    valueAnimation.snapTo(target)
                    updateVelocity()
                } else {
                    valueAnimation.animateTo(target, valueAnimationSpec) { updateVelocity() }
                }
            }
        }
    }

    /** 程序化切换立即起步；速度弹簧在后台并行衰减，不阻塞胶囊位置。 */
    fun animateToValue(value: Float) {
        tapTarget = null
        val target = value.coerceIn(valueRange)
        valueJob?.cancel()
        valueJob = animationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutatorMutex.mutate {
                launch { velocityAnimation.animateTo(0f, velocityAnimationSpec) }
                valueAnimation.animateTo(target, valueAnimationSpec) { updateVelocity() }
            }
        }
    }

    private fun updateVelocity() {
        velocityTracker.addPosition(
            Clock.System.now().toEpochMilliseconds(),
            Offset(value, 0f),
        )
        val targetVelocity = velocityTracker.calculateVelocity().x /
            (valueRange.endInclusive - valueRange.start)
        animationScope.launch { velocityAnimation.animateTo(targetVelocity, velocityAnimationSpec) }
    }
}
