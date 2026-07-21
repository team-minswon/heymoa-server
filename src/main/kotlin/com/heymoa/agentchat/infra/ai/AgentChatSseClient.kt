package com.heymoa.agentchat.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.analysis.infra.ai.AnalysisProperties
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.io.InputStream

/**
 * heymoa-ai의 agent 채팅 SSE 스트림을 소비한다. 수신 프레임마다 onEvent(eventName, dataJson)로
 * 변환 없이 전달(passthrough)하고, 정상 종료(message_end) 시 그 content를 반환한다.
 * error(또는 message_end 없이 종료) 시 null → assistant 응답을 tee하지 않는다.
 * heymoa-ai는 analysis와 동일 서비스라 base-url은 AnalysisProperties.ai를 공유한다.
 */
@Component
class AgentChatSseClient(
    restClientBuilder: RestClient.Builder,
    properties: AnalysisProperties,
    private val objectMapper: ObjectMapper,
) {
    private val restClient = restClientBuilder.baseUrl(properties.ai.baseUrl.toString()).build()

    fun stream(chatId: String, request: AgentChatMessageApiRequest, onEvent: (String, String) -> Unit): String? =
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/messages", chatId)
            .accept(MediaType.TEXT_EVENT_STREAM)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request)
            .exchange { _, response -> parse(response.body, onEvent) }

    private fun parse(input: InputStream, onEvent: (String, String) -> Unit): String? {
        var eventName: String? = null
        var finalContent: String? = null
        val data = StringBuilder()

        fun flushFrame() {
            val name = eventName ?: return
            val payload = data.toString()
            onEvent(name, payload)
            when (name) {
                EVENT_MESSAGE_END -> finalContent = contentOf(payload)
                EVENT_ERROR -> finalContent = null
            }
            eventName = null
            data.setLength(0)
        }

        input.bufferedReader().useLines { lines ->
            for (line in lines) {
                when {
                    line.startsWith("event:") -> eventName = line.substringAfter("event:").trim()

                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append("\n")
                        data.append(line.substringAfter("data:").trim())
                    }

                    line.isBlank() -> flushFrame()
                }
            }
        }
        // 마지막 프레임이 빈 줄 없이 EOF로 끝난 경우에도 방출한다.
        flushFrame()
        return finalContent
    }

    private fun contentOf(payload: String): String? =
        runCatching { objectMapper.readTree(payload).path("content").asText(null) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
        private const val EVENT_ERROR = "error"
    }
}
