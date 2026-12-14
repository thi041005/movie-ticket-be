package com.example.androidApp.services

import com.example.androidApp.dtos.ChatMessage

interface OpenRouterGateway {
    fun complete(messages: List<ChatMessage>): String
}
