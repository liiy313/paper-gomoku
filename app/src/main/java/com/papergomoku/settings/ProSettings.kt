package com.papergomoku.settings

import android.content.Context
import com.papergomoku.model.AnalysisTier
import com.papergomoku.model.GameState

/** v2.0 专业模式的本地设置（SharedPreferences，不上传）。 */
class ProSettings(context: Context) {
    private val prefs = context.getSharedPreferences("paper_gomoku_v2", Context.MODE_PRIVATE)

    var autoResourceMode: Boolean
        get() = prefs.getBoolean(KEY_AUTO, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO, value).apply()

    var tier: AnalysisTier
        get() = AnalysisTier.fromName(prefs.getString(KEY_TIER, null))
        set(value) = prefs.edit().putString(KEY_TIER, value.name).apply()

    var entryColor: Int
        get() = prefs.getInt(KEY_ENTRY_COLOR, GameState.BLACK).takeIf { it == GameState.BLACK || it == GameState.WHITE } ?: GameState.BLACK
        set(value) = prefs.edit().putInt(KEY_ENTRY_COLOR, value).apply()

    var analyzeColor: Int
        get() = prefs.getInt(KEY_ANALYZE_COLOR, GameState.BLACK).takeIf { it == GameState.BLACK || it == GameState.WHITE } ?: GameState.BLACK
        set(value) = prefs.edit().putInt(KEY_ANALYZE_COLOR, value).apply()

    var proMode: Boolean
        get() = prefs.getBoolean(KEY_PRO_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_PRO_MODE, value).apply()

    /** 自动模式始终启用所有兼容组件；手动模式尊重用户的停用选择。 */
    fun isVerifierEnabled(id: String): Boolean =
        if (autoResourceMode) true else prefs.getBoolean("verifier_$id", true)

    fun setVerifierEnabled(id: String, enabled: Boolean) {
        prefs.edit().putBoolean("verifier_$id", enabled).apply()
    }

    fun isModelEnabled(id: String): Boolean =
        if (autoResourceMode) true else prefs.getBoolean("model_$id", true)

    fun setModelEnabled(id: String, enabled: Boolean) {
        prefs.edit().putBoolean("model_$id", enabled).apply()
    }

    var lastBenchmarkJson: String?
        get() = prefs.getString(KEY_BENCH_JSON, null)
        set(value) = prefs.edit().putString(KEY_BENCH_JSON, value).apply()

    var lastBenchmarkAt: Long
        get() = prefs.getLong(KEY_BENCH_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_BENCH_AT, value).apply()

    var lastLlmBenchmarkJson: String?
        get() = prefs.getString(KEY_LLM_BENCH_JSON, null)
        set(value) = prefs.edit().putString(KEY_LLM_BENCH_JSON, value).apply()

    var lastLlmBenchmarkAt: Long
        get() = prefs.getLong(KEY_LLM_BENCH_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LLM_BENCH_AT, value).apply()

    /** 仅清除引擎/语言模型实测历史记录；不改动其他设置、模型或引擎文件。 */
    fun clearBenchmarkRecords() {
        prefs.edit()
            .remove(KEY_BENCH_JSON)
            .remove(KEY_BENCH_AT)
            .remove(KEY_LLM_BENCH_JSON)
            .remove(KEY_LLM_BENCH_AT)
            .apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_AUTO = "auto_resource_mode"
        private const val KEY_TIER = "analysis_tier"
        private const val KEY_ENTRY_COLOR = "entry_color"
        private const val KEY_ANALYZE_COLOR = "analyze_color"
        private const val KEY_PRO_MODE = "pro_mode"
        private const val KEY_BENCH_JSON = "last_benchmark_json"
        private const val KEY_BENCH_AT = "last_benchmark_at"
        private const val KEY_LLM_BENCH_JSON = "last_llm_benchmark_json"
        private const val KEY_LLM_BENCH_AT = "last_llm_benchmark_at"
    }
}