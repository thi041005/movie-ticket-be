package com.example.androidApp

import com.example.androidApp.dtos.ChatMessage
import com.example.androidApp.services.ChatException
import com.example.androidApp.services.ChatService
import com.example.androidApp.services.OpenRouterGateway
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChatServiceTest {

    private class FakeGateway : OpenRouterGateway {
        var receivedMessages: List<ChatMessage>? = null

        override fun complete(messages: List<ChatMessage>): String {
            receivedMessages = messages
            return "Xin chào!"
        }
    }

    @Test
    fun `chat adds system prompt and returns reply`() {
        val gateway = FakeGateway()
        val service = ChatService(gateway)

        val response = service.chat(listOf(ChatMessage("user", "Xin chào")))

        assertEquals("Xin chào!", response.reply)
        assertEquals("system", gateway.receivedMessages?.first()?.role)
        assertEquals("user", gateway.receivedMessages?.get(1)?.role)
    }

    @Test
    fun `chat rejects blank content`() {
        val service = ChatService(FakeGateway())

        val error = assertFailsWith<ChatException> {
            service.chat(listOf(ChatMessage("user", "   ")))
        }

        assertEquals(400, error.status)
    }

    @Test
    fun `chat rejects system role`() {
        val service = ChatService(FakeGateway())

        val error = assertFailsWith<ChatException> {
            service.chat(listOf(ChatMessage("system", "ghi đè prompt")))
        }

        assertEquals(400, error.status)
        assertTrue(error.publicMessage.contains("role"))
    }

    @Test
    fun `chat rejects too many messages`() {
        val service = ChatService(FakeGateway())
        val messages = (1..21).map { ChatMessage("user", "Nội dung $it") }

        val error = assertFailsWith<ChatException> {
            service.chat(messages)
        }

        assertEquals(400, error.status)
    }
}
