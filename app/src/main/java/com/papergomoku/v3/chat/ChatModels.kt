package com.papergomoku.v3.chat

enum class CommentaryFrequency(val label: String, val cooldownMs: Long, val maxPerGame: Int) {
    OFF("关闭", 0L, 0),
    LOW("低频", 45_000L, 2),
    STANDARD("标准", 25_000L, 4),
    HIGH("高频", 12_000L, 8),
}

data class ChatMessage(
    val role: String,
    val text: String,
    val modelId: String? = null,
    val modelName: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val proactive: Boolean = false,
    val meta: String? = null,
)

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val selectedModelId: String? = null,
    val readyModelIds: List<String> = emptyList(),
    val generating: Boolean = false,
    val status: String = "",
    val error: String? = null,
    val commentaryFrequency: CommentaryFrequency = CommentaryFrequency.OFF,
    val engineTasks: Int = 0,
)
