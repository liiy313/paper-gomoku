package com.papergomoku.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

data class SystemSnapshot(
    val availRamMb: Long,
    val totalRamMb: Long,
    val lowMemory: Boolean,
    val batteryTempC: Double?,
    val batteryPercent: Int?,
    val charging: Boolean,
    val powerSave: Boolean,
    val cpuCores: Int
) {
    fun summary(): String {
        val temp = batteryTempC?.let { String.format(java.util.Locale.US, "%.1f°C", it) } ?: "未报告"
        val pct = batteryPercent?.let { "$it%" } ?: "—"
        return "可用内存 ${availRamMb}MB / ${totalRamMb}MB · 电池 $pct ${if (charging) "充电中" else "未充电"} · 温度 $temp · ${cpuCores} 核${if (powerSave) " · 省电模式" else ""}"
    }
}

/**
 * 真实读取 Android 系统可用内存、电池温度、充电与省电状态，用于分阶段调度与降载。
 * 阈值保守：宁可不启用语言模型，也不让设备卡顿/闪退。所有值来自系统 API，没有模拟或编造。
 */
object SystemMonitor {
    const val MIN_RAM_FOR_LLM_MB = 650L
    const val MIN_RAM_FOR_VERIFIERS_MB = 260L
    const val MAX_BATTERY_TEMP_FOR_LLM_C = 42.0

    fun snapshot(context: Context): SystemSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val availMb = mi.availMem / 1048576L
        val totalMb = mi.totalMem / 1048576L
        var tempC: Double? = null
        var percent: Int? = null
        var charging = false
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        if (batteryIntent != null) {
            val tenths = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (tenths != Int.MIN_VALUE && tenths > 0) tempC = tenths / 10.0
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) percent = (level * 100 / scale)
            val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            if (plugged != 0) charging = true
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = pm?.isPowerSaveMode ?: false
        return SystemSnapshot(
            availRamMb = availMb,
            totalRamMb = totalMb,
            lowMemory = mi.lowMemory,
            batteryTempC = tempC,
            batteryPercent = percent,
            charging = charging,
            powerSave = powerSave,
            cpuCores = Runtime.getRuntime().availableProcessors()
        )
    }

    data class LlmGate(val allowed: Boolean, val reason: String)

    fun llmGate(snapshot: SystemSnapshot, tierLabel: String): LlmGate {
        if (snapshot.availRamMb < MIN_RAM_FOR_LLM_MB) {
            return LlmGate(false, "可用内存仅 ${snapshot.availRamMb}MB（低于 ${MIN_RAM_FOR_LLM_MB}MB），已跳过语言模型以保证稳定")
        }
        val temp = snapshot.batteryTempC
        if (temp != null && temp >= MAX_BATTERY_TEMP_FOR_LLM_C) {
            return LlmGate(false, "电池温度 ${String.format(java.util.Locale.US, "%.1f", temp)}°C ≥ ${MAX_BATTERY_TEMP_FOR_LLM_C.toInt()}°C，已降载跳过语言模型")
        }
        if (snapshot.powerSave && tierLabel != "Ultra Max") {
            return LlmGate(false, "系统处于省电模式，已跳过语言模型（切换 Ultra Max 或关闭省电后可启用）")
        }
        return LlmGate(true, "系统资源允许运行本地语言模型（可用 ${snapshot.availRamMb}MB，温度 ${temp?.let { String.format(java.util.Locale.US, "%.1f°C", it) } ?: "未报告"}）")
    }

    fun verifierGate(snapshot: SystemSnapshot): LlmGate {
        if (snapshot.availRamMb < MIN_RAM_FOR_VERIFIERS_MB) {
            return LlmGate(false, "可用内存仅 ${snapshot.availRamMb}MB，临时停用第二/第三引擎以自保")
        }
        return LlmGate(true, "")
    }

    fun suggestedThreads(snapshot: SystemSnapshot): Int {
        val byCores = (snapshot.cpuCores / 2).coerceIn(2, 4)
        return if (snapshot.powerSave) maxOf(1, byCores - 1) else byCores
    }
}