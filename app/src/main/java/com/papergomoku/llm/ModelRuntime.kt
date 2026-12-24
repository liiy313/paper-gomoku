package com.papergomoku.llm

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 仅用于 UI 观测的本地推理运行时登记表。
 * 由 LlamaCli.generate 在真实 llama-cli 进程存活期间登记/注销，
 * 不参与推理参数、输出或生命周期决策；用于在模型页如实地展示「已加载 / 正在推理」。
 */
object ModelRuntime {
    private val active = ConcurrentHashMap<String, AtomicInteger>()
    private val resident = ConcurrentHashMap<String, AtomicInteger>()
    private val startedAt = ConcurrentHashMap<String, Long>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanged() {
        listeners.forEach { runCatching { it() } }
    }

    fun beginInference(modelId: String) {
        active.computeIfAbsent(modelId) { AtomicInteger(0) }.incrementAndGet()
        startedAt.putIfAbsent(modelId, System.currentTimeMillis())
        notifyChanged()
    }

    fun endInference(modelId: String) {
        val counter = active[modelId] ?: return
        if (counter.decrementAndGet() <= 0) {
            active.remove(modelId, counter)
            if ((resident[modelId]?.get() ?: 0) <= 0) startedAt.remove(modelId)
        }
        notifyChanged()
    }

    fun isGenerating(modelId: String): Boolean = (active[modelId]?.get() ?: 0) > 0

    fun isActive(modelId: String): Boolean = isGenerating(modelId) || (resident[modelId]?.get() ?: 0) > 0

    fun activeIds(): Set<String> = (active.keys + resident.keys).filterTo(mutableSetOf()) { isActive(it) }

    fun activeStartedAt(modelId: String): Long? = if (isActive(modelId)) startedAt[modelId] else null

    fun beginResident(modelId: String) {
        resident.computeIfAbsent(modelId) { AtomicInteger(0) }.incrementAndGet()
        startedAt.putIfAbsent(modelId, System.currentTimeMillis())
        notifyChanged()
    }

    fun endResident(modelId: String) {
        val counter = resident[modelId] ?: return
        if (counter.decrementAndGet() <= 0) {
            resident.remove(modelId, counter)
            if (!isGenerating(modelId)) startedAt.remove(modelId)
        }
        notifyChanged()
    }

    fun resetForTest() {
        active.clear()
        resident.clear()
        startedAt.clear()
        notifyChanged()
    }
}
