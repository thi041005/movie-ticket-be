package com.example.androidApp.dtos

data class ChatMessage(
    val role: String,
    val content: String
)

data class ChatRequest(
    val messages: List<ChatMessage>? = null
)

data class ChatResponse(
    val reply: String
)
