package com.example.androidApp

import com.example.androidApp.dtos.ChatMessage
import com.example.androidApp.services.ChatException
import com.example.androidApp.services.OpenRouterClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OpenRouterClientTest {

    @Test
    fun `missing API key is reported safely`() {
        val client = OpenRouterClient(
            apiKey = "",
            model = "test-model",
            baseUrl = "https://openrouter.ai/api/v1",
            timeoutMillis = 30000
        )

        val error = assertFailsWith<ChatException> {
            client.complete(listOf(ChatMessage("user", "Xin chào")))
        }

        assertEquals(503, error.status)
    }

    @Test
    fun `missing model is reported safely`() {
        val client = OpenRouterClient(
            apiKey = "test-key",
            model = "",
            baseUrl = "https://openrouter.ai/api/v1",
            timeoutMillis = 30000
        )

        val error = assertFailsWith<ChatException> {
            client.complete(listOf(ChatMessage("user", "Xin chào")))
        }

        assertEquals(503, error.status)
    }
}
