package com.papergomoku.llm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * 本地推理资源仲裁器：棋力引擎（Rapfi / PentaZen / blupig）永远优先于聊天模型。
 *
 * - 任一棋力引擎进程存活时 engineBusy=true；
 * - 聊天推理通过 isCancelled 检查该标志，发现引擎需要资源会在 100ms 轮询内强制销毁 llama-cli 子进程；
 * - 引擎任务结束前聊天开始前等待会拒绝启动，不会占着内存不放。
 */
object LocalInferenceCoordinator {
    private val activeEngines = AtomicInteger(0)

    var engineBusy: Boolean by mutableStateOf(false)
        private set

    val activeEngineTasks: Int get() = activeEngines.get()

    fun beginEngineTask() {
        activeEngines.incrementAndGet()
        engineBusy = true
    }

    fun endEngineTask() {
        val left = activeEngines.decrementAndGet()
        if (left <= 0) {
            activeEngines.set(0)
            engineBusy = false
        }
    }

    /** 仅测试/进程重置使用；生产中必须由引擎任务 finally 平衡调用 endEngineTask。 */
    internal fun resetForTest() {
        activeEngines.set(0)
        engineBusy = false
    }

    suspend fun awaitEngineIdle(maxWaitMs: Long, isCancelled: () -> Boolean = { false }): Boolean {
        val deadline = System.currentTimeMillis() + max(0L, maxWaitMs)
        while (engineBusy || activeEngines.get() > 0) {
            if (isCancelled() || System.currentTimeMillis() >= deadline) return false
            delay(40)
        }
        return true
    }
}
