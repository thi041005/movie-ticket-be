package com.example.androidApp.controllers.user

import com.example.androidApp.dtos.ChatRequest
import com.example.androidApp.dtos.ChatResponse
import com.example.androidApp.dtos.Message
import com.example.androidApp.services.ChatException
import com.example.androidApp.services.ChatService
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("user")
class ChatController(
    private val chatService: ChatService
) {
    @PostMapping("/chat")
    fun chat(@RequestBody(required = false) request: ChatRequest?): ResponseEntity<Any> {
        return try {
            val response: ChatResponse = chatService.chat(request?.messages)
            ResponseEntity.ok(response)
        } catch (error: ChatException) {
            ResponseEntity.status(error.status).body(Message(error.publicMessage))
        } catch (error: Exception) {
            ResponseEntity.status(500).body(Message("Không thể xử lý yêu cầu chat lúc này."))
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadableRequest(error: HttpMessageNotReadableException): ResponseEntity<Message> {
        return ResponseEntity.status(400).body(Message("Dữ liệu request không hợp lệ."))
    }
}
