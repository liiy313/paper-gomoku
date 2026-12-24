package com.papergomoku.llm

/**
 * 三个本地语言模型的真实目录（不同模型系列，均为 Apache-2.0，GGUF 量化，经 llama.cpp CPU 推理）。
 * 模型文件不塞进 APK，首次由用户主动确认后下载并做 SHA-256 校验，之后完全离线。
 * 大小/哈希来自 HuggingFace 仓库文件元数据，已在本机实际下载校验 MiniCPM4-0.5B。
 */
data class LocalModelSpec(
    val id: String,
    val role: String,
    val roleShort: String,
    val displayName: String,
    val family: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val license: String,
    val sourceUrl: String,
    val version: String,
    val quant: String,
    val downloadUrls: List<String>,
    /** 默认使用 GGUF 内原生模板；仅确有兼容性证据时才允许覆盖。 */
    val chatTemplate: String? = null
) {
    val sizeMb: Double get() = sizeBytes / 1048576.0
    val hfRepoPath: String get() = sourceUrl.removePrefix("https://huggingface.co/")
}

object ModelCatalog {
    const val QWEN_ID = "qwen2.5-1.5b-instruct-q3km"
    const val DEEPSEEK_ID = "deepseek-r1-distill-qwen-1.5b-q3km"
    const val MINICPM_ID = "minicpm4-0.5b-qat-int4"

    val models: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = QWEN_ID,
            role = "主力语言模型",
            roleShort = "主力",
            displayName = "Qwen2.5-1.5B-Instruct",
            family = "Qwen2.5（阿里）",
            fileName = "qwen2.5-1.5b-instruct-q3_k_m.gguf",
            sizeBytes = 924_455_968L,
            sha256 = "58cb5c05ecef48e82961f1a2be6544145ea26136f69dddda4bbbd092f0e4b993",
            license = "Apache-2.0",
            sourceUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            version = "q3_k_m · 2026-12 仓库快照",
            quant = "Q3_K_M（GGUF）",
            downloadUrls = listOf(
                "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q3_k_m.gguf",
                "https://hf-mirror.com/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q3_k_m.gguf"
            )
        ),
        LocalModelSpec(
            id = DEEPSEEK_ID,
            role = "独立审查语言模型",
            roleShort = "审查",
            displayName = "DeepSeek-R1-Distill-Qwen-1.5B",
            family = "DeepSeek-R1 蒸馏系列（unsloth GGUF 转换）",
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B-Q3_K_M.gguf",
            sizeBytes = 924_456_544L,
            sha256 = "9631fc9350f681a4eef14e335a84868f33dd585c4854cd27a83cb202fa09cf8c",
            license = "Apache-2.0（HuggingFace 模型卡标注）",
            sourceUrl = "https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
            version = "Q3_K_M · 2026-12 仓库快照",
            quant = "Q3_K_M（GGUF）",
            downloadUrls = listOf(
                "https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q3_K_M.gguf",
                "https://hf-mirror.com/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q3_K_M.gguf"
            )
        ),
        LocalModelSpec(
            id = MINICPM_ID,
            role = "补充分析语言模型",
            roleShort = "补充",
            displayName = "MiniCPM4-0.5B-QAT (Int4)",
            family = "MiniCPM4（OpenBMB）",
            fileName = "MiniCPM4-0.5B-QAT-Int4_gptq_aware_q4_0.gguf",
            sizeBytes = 265_307_040L,
            sha256 = "fa4ad3f448355578ce5e4021204be319e5a3cb665fb173607f92bc139c96a290",
            license = "Apache-2.0",
            sourceUrl = "https://huggingface.co/openbmb/MiniCPM4-0.5B-QAT-Int4-GGUF",
            version = "QAT Int4 · 2026-12 仓库快照",
            quant = "Q4_0（QAT Int4 GGUF）",
            downloadUrls = listOf(
                "https://huggingface.co/openbmb/MiniCPM4-0.5B-QAT-Int4-GGUF/resolve/main/MiniCPM4-0.5B-QAT-Int4_gptq_aware_q4_0.gguf",
                "https://hf-mirror.com/openbmb/MiniCPM4-0.5B-QAT-Int4-GGUF/resolve/main/MiniCPM4-0.5B-QAT-Int4_gptq_aware_q4_0.gguf"
            )
        )
    )

    fun byId(id: String): LocalModelSpec? = models.firstOrNull { it.id == id }
    val totalBytes: Long get() = models.sumOf { it.sizeBytes }
}