package com.heymoa.agentchat.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.analysis.infra.ai.AnalysisProperties
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.io.InputStream

/**
 * heymoa-ai의 agent 채팅 SSE 스트림을 소비한다. 수신 프레임마다 onEvent(eventName, dataJson)로
 * 변환 없이 전달(passthrough)하고, 정상 종료(message_end) 시 그 content를 반환한다.
 * error 이벤트로 끝나면 null(assistant tee 안 함, web은 이미 error 이벤트를 받음).
 * upstream 비-2xx나 종료 이벤트 없이 끊기면 [AgentChatStreamException] → web SSE를 오류 종료.
 * heymoa-ai는 analysis와 동일 서비스라 base-url은 AnalysisProperties.ai를 공유한다.
 */
@Component
class AgentChatSseClient(
    restClientBuilder: RestClient.Builder,
    properties: AnalysisProperties,
    private val objectMapper: ObjectMapper,
) {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(sseRequestFactory())
        .build()

    fun stream(
        chatId: String,
        request: AgentChatMessageApiRequest,
        isCancelled: () -> Boolean = { false },
        onEvent: (String, String) -> Unit,
    ): String? = restClient.post()
        .uri("/internal/v1/agent-chats/{chatId}/messages", chatId)
        .accept(MediaType.TEXT_EVENT_STREAM)
        .contentType(MediaType.APPLICATION_JSON)
        .body(request)
        .exchange { _, response ->
            if (!response.statusCode.is2xxSuccessful) {
                throw AgentChatStreamException("heymoa-ai가 SSE 대신 ${response.statusCode} 를 반환했습니다.")
            }
            parse(response.body, isCancelled, onEvent)
        }

    private fun parse(input: InputStream, isCancelled: () -> Boolean, onEvent: (String, String) -> Unit): String? {
        var eventName: String? = null
        var finalContent: String? = null
        var terminated = false
        val data = StringBuilder()

        fun flushFrame() {
            val name = eventName ?: return
            val payload = data.toString()
            when (name) {
                EVENT_MESSAGE_END -> {
                    // 계약상 message_end에는 content가 반드시 있다. 없거나 파싱 실패면 조용히 tee를
                    // 건너뛰지 말고 스트림을 실패시킨다(error 이벤트의 의도된 null과 구분).
                    // content는 fallible sink 호출 전에 확보한다(web 끊김으로 send가 던져도 tee 보존).
                    finalContent = contentOf(payload)
                        ?: throw AgentChatStreamException("message_end에 유효한 content가 없습니다.")
                    terminated = true
                    runCatching { onEvent(name, payload) }
                }

                EVENT_ERROR -> {
                    finalContent = null
                    terminated = true
                    runCatching { onEvent(name, payload) }
                }

                else -> onEvent(name, payload)
            }
            eventName = null
            data.setLength(0)
        }

        input.bufferedReader().useLines { lines ->
            for (line in lines) {
                // 취소는 이름 있는 이벤트가 아니라 입력 행마다 확인한다 — comment(`: ping`)만 흐르는
                // 스트림에서는 콜백이 호출되지 않아 연결과 스레드가 무기한 남는다.
                if (isCancelled()) throw AgentChatStreamException("클라이언트 연결이 종료되었습니다.")
                when {
                    line.startsWith("event:") -> eventName = line.substringAfter("event:").trim()

                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append("\n")
                        data.append(line.substringAfter("data:").trim())
                    }

                    line.isBlank() -> flushFrame()
                }
                // 종료 프레임을 처리했으면 EOF까지 기다리지 않는다(upstream이 연결을 열어두면
                // read timeout이 정상 message_end를 예외로 바꿔 tee를 잃는다).
                if (terminated) break
            }
        }
        flushFrame()

        if (!terminated) {
            throw AgentChatStreamException("SSE 스트림이 종료 이벤트(message_end/error) 없이 끊겼습니다.")
        }
        return finalContent
    }

    private fun contentOf(payload: String): String? = runCatching {
        // 계약상 content는 문자열이다. 123/true 같은 비문자열은 asText가 강제 변환하므로
        // isTextual로 걸러 malformed 프레임이 성공으로 둔갑하지 않게 한다.
        objectMapper.readTree(payload).path("content").takeIf { it.isTextual }?.asText()
    }.getOrNull()
        ?.takeIf { it.isNotEmpty() }

    private fun sseRequestFactory(): ClientHttpRequestFactory = SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(CONNECT_TIMEOUT_MS)
        // SSE는 이벤트 사이 간격이 있으므로 일반 REST보다 긴 read timeout. 무한 정지(스레드 점유)는 방지.
        setReadTimeout(READ_TIMEOUT_MS)
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
        private const val EVENT_ERROR = "error"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 60_000
    }
}
