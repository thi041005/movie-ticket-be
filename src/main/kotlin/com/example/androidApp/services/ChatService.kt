package com.example.androidApp.services

import com.example.androidApp.dtos.ChatMessage
import com.example.androidApp.dtos.ChatResponse
import org.springframework.stereotype.Service

@Service
class ChatService(
    private val openRouterGateway: OpenRouterGateway
) {
    companion object {
        private const val MAX_MESSAGES = 20
        private const val MAX_MESSAGE_LENGTH = 2000
        private const val MAX_TOTAL_LENGTH = 12000
    }

    private val SYSTEM_PROMPT = """
        Bạn là Cinema AI Assistant, một trợ lý AI được tích hợp trong ứng dụng Movie Ticket Booking.
        Nhiệm vụ: hỗ trợ người dùng về phim ảnh, rạp chiếu, thể loại phim và cách sử dụng ứng dụng đặt vé.
        Giao tiếp bằng tiếng Việt tự nhiên, thân thiện, ngắn gọn và đúng trọng tâm.
        Không tự bịa lịch chiếu, giá vé, tình trạng ghế hoặc xác nhận đã đặt vé thành công.
        Không khẳng định quyền truy cập database, dữ liệu nội bộ hoặc thông tin thời gian thực.
        Nếu thiếu dữ liệu, hãy nói rõ rằng AI chưa có quyền truy cập dữ liệu đó.
        Nếu câu hỏi không liên quan đến phim ảnh hoặc ứng dụng, hãy lịch sự hướng người dùng quay lại phạm vi hỗ trợ.
        Trong phiên bản này, AI chỉ dựa trên kiến thức mô hình và thông tin người dùng cung cấp.
    """.trimIndent()

    fun chat(messages: List<ChatMessage>?): ChatResponse {
        if (messages.isNullOrEmpty()) {
            throw ChatException(400, "Danh sách tin nhắn không được để trống.")
        }
        if (messages.size > MAX_MESSAGES) {
            throw ChatException(400, "Chỉ cho phép tối đa $MAX_MESSAGES tin nhắn trong một yêu cầu.")
        }

        var totalLength = 0
        val sanitized = messages.map { message ->
            val role = message.role.trim().lowercase()
            if (role != "user" && role != "assistant") {
                throw ChatException(400, "Tin nhắn chỉ được có role user hoặc assistant.")
            }

            val content = message.content.trim()
            if (content.isEmpty()) {
                throw ChatException(400, "Nội dung tin nhắn không được để trống.")
            }
            if (content.length > MAX_MESSAGE_LENGTH) {
                throw ChatException(400, "Mỗi tin nhắn chỉ được tối đa $MAX_MESSAGE_LENGTH ký tự.")
            }

            totalLength += content.length
            if (totalLength > MAX_TOTAL_LENGTH) {
                throw ChatException(400, "Tổng độ dài hội thoại vượt giới hạn cho phép.")
            }
            ChatMessage(role, content)
        }

        val providerMessages = buildList {
            add(ChatMessage("system", SYSTEM_PROMPT))
            addAll(sanitized)
        }

        val reply = openRouterGateway.complete(providerMessages)
        if (reply.isBlank()) {
            throw ChatException(502, "AI Provider không trả về nội dung phản hồi.")
        }
        return ChatResponse(reply)
    }
}
