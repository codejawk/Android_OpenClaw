package com.example.aiagent.ui

/**
 * ChatMessage — data model for a single chat bubble.
 *
 * @param role       "user" or "assistant"
 * @param content    The displayed text. Mutable so the adapter can update it in-place
 *                   (e.g., replace "⏳ Thinking…" with the final response).
 * @param isLoading  True while awaiting the model response — adapter shows a different style.
 */
data class ChatMessage(
    val role: String,
    var content: String,
    var isLoading: Boolean = false
)
