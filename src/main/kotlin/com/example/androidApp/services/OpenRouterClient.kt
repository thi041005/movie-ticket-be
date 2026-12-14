package com.example.androidApp.services

import com.example.androidApp.dtos.ChatMessage
import com.fasterxml.jackson.databind.JsonNode
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException

@Component
class OpenRouterClient(
    @Value("\${openrouter.api-key:}") private val apiKey: String,
    @Value("\${openrouter.model:}") private val model: String,
    @Value("\${openrouter.base-url:https://openrouter.ai/api/v1}") baseUrl: String,
    @Value("\${openrouter.timeout-millis:30000}") timeoutMillis: Long
) : OpenRouterGateway {

    private val restClient: RestClient

    init {
        val timeout = timeoutMillis.coerceIn(1000L, 120000L).toInt()
        val requestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(timeout)
            setReadTimeout(timeout)
        }
        restClient = RestClient.builder()
            .requestFactory(requestFactory)
            .baseUrl(baseUrl.trimEnd('/'))
            .build()
    }

    override fun complete(messages: List<ChatMessage>): String {
        if (apiKey.isBlank()) {
            throw ChatException(503, "Dịch vụ AI chưa được cấu hình. Vui lòng thử lại sau.")
        }
        if (model.isBlank()) {
            throw ChatException(503, "Model AI chưa được cấu hình. Vui lòng thử lại sau.")
        }

        val payload = linkedMapOf<String, Any>(
            "model" to model,
            "messages" to messages.map { linkedMapOf("role" to it.role, "content" to it.content) },
            "temperature" to 0.7
        )

        try {
            val body: JsonNode = restClient.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer $apiKey")
                .header("HTTP-Referer", "http://localhost")
                .header("X-Title", "Cinema Ticket App")
                .body(payload)
                .retrieve()
                .body(JsonNode::class.java)
                ?: throw ChatException(502, "AI Provider trả về dữ liệu không hợp lệ.")

            val content = body.path("choices").path(0).path("message").path("content")
            if (!content.isTextual || content.asText().isBlank()) {
                throw ChatException(502, "AI Provider không trả về nội dung phản hồi.")
            }
            return content.asText().trim()
        } catch (error: ChatException) {
            throw error
        } catch (error: ResourceAccessException) {
            throw ChatException(504, "Không thể kết nối tới dịch vụ AI. Vui lòng thử lại.")
        } catch (error: RestClientResponseException) {
            val status = error.statusCode.value()
            throw when (status) {
                400 -> ChatException(502, "Yêu cầu tới AI Provider không hợp lệ.")
                401 -> ChatException(502, "Thông tin xác thực AI Provider không hợp lệ.")
                402 -> ChatException(429, "Dịch vụ AI tạm hết lượt sử dụng. Vui lòng thử lại sau.")
                429 -> ChatException(429, "Dịch vụ AI đang quá tải. Vui lòng thử lại sau.")
                500, 502, 503 -> ChatException(502, "Dịch vụ AI đang tạm gián đoạn. Vui lòng thử lại sau.")
                else -> ChatException(502, "Không thể nhận phản hồi từ dịch vụ AI.")
            }
        } catch (error: Exception) {
            throw ChatException(502, "Không thể kết nối tới dịch vụ AI.")
        }
    }
}
