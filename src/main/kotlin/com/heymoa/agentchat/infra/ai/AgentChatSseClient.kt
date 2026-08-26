package com.heymoa.agentchat.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.infra.ai.dto.ResumeApprovalApiRequest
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
        onLine: () -> Unit = {},
        onEvent: (String, String) -> Unit,
    ): String? = consume(
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/messages", chatId)
            .accept(MediaType.TEXT_EVENT_STREAM)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request),
        onLine,
        onEvent,
    )

    /**
     * 중단된 도구 실행을 재개하고 **답의 나머지 절반을 같은 모양의 SSE 로 받는다.**
     *
     * 예전에는 별도 클라이언트가 204 만 받았고 재개 프레임은 **1차 스트림으로** 왔다. 그러면
     * 승인 대기 동안 그 연결이 살아 있어야 하는데, **사람을 기다리는 시간은 연결이 버티는
     * 시간보다 길다** (APP-487).
     *
     * `stream` 과 같은 factory 를 쓴다 — 재개도 스트림이라 **이벤트 간격만큼 기다려야 한다.**
     * 옛 클라이언트의 10초 read timeout 이면 첫 토큰 전에 끊긴다.
     */
    fun resume(
        chatId: String,
        approvalId: String,
        request: ResumeApprovalApiRequest,
        onLine: () -> Unit = {},
        onEvent: (String, String) -> Unit,
    ): String? = consume(
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, approvalId)
            .accept(MediaType.TEXT_EVENT_STREAM)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request),
        onLine,
        onEvent,
    )

    private fun consume(
        spec: RestClient.RequestBodySpec,
        onLine: () -> Unit,
        onEvent: (String, String) -> Unit,
    ): String? = spec
        .exchange { _, response ->
            if (!response.statusCode.is2xxSuccessful) {
                // **스트림이 열리기 전에 받은 상태 코드다.** 4xx 는 같은 요청을 다시 보내도 또
                // 거절되므로 재시도 불가로 굳힌다 — 화면이 「다시 시도」를 안 그린다.
                throw AgentChatStreamException(
                    "heymoa-ai가 SSE 대신 ${response.statusCode} 를 반환했습니다.",
                    failureCode = if (response.statusCode.is4xxClientError) {
                        TurnFailureCode.UPSTREAM_REJECTED
                    } else {
                        TurnFailureCode.UPSTREAM_ERROR
                    },
                )
            }
            parse(response.body, onLine, onEvent)
        }

    private fun parse(input: InputStream, onLine: () -> Unit, onEvent: (String, String) -> Unit): String? {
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
                // 이름 있는 이벤트가 아니라 입력 행마다 호출자에게 제어를 넘긴다 — comment(`: ping`)만
                // 흐르는 스트림에서는 onEvent가 불리지 않아 취소 확인이 통째로 멈춘다.
                // 호출자가 던지는 예외는 그대로 전파되어 중계를 끊는다.
                onLine()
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
            throw AgentChatStreamException(
                "SSE 스트림이 종료 이벤트(message_end/error) 없이 끊겼습니다.",
                failureCode = TurnFailureCode.STREAM_INTERRUPTED,
            )
        }
        return finalContent
    }

    private fun contentOf(payload: String): String? = runCatching {
        // 계약상 content는 문자열이다. 123/true 같은 비문자열은 asText가 강제 변환하므로
        // isTextual로 걸러 malformed 프레임이 성공으로 둔갑하지 않게 한다.
        objectMapper.readTree(payload).path("content").takeIf { it.isTextual }?.asText()
    }.getOrNull()
        // ★ **`isNotEmpty` 가 아니라 `isNotBlank` 다.** 답변 행의 불변식이
        // `require(content.isNotBlank())`(`AgentChatMessage:69`)인데 여기만 느슨하면,
        // `"   "` 가 **여기를 통과한 뒤 저장에서 던진다.** 그때는 이미 턴이 `COMPLETED` 로
        // 굳은 뒤라 `settleTurn` 의 `settleIfLive` 가 0행이고, **종료 프레임이 영영 안 나간다** —
        // 붙어 있는 스트림이 30분(`SSE_TIMEOUT`)을 매달린 채 구독 슬롯을 문다.
        //
        // 여기서 걸러야 `message_end에 유효한 content가 없습니다` 예외로 떨어져
        // 정상 실패 경로(`turn_failed`)를 탄다. `thinkingText` 는 이미 `isNotBlank` 다.
        ?.takeIf { it.isNotBlank() }

    /**
     * SSE 전용 factory. read timeout이 일반 REST보다 길어야 해서 auto-config된 것을 안 쓴다.
     *
     * **[SimpleClientHttpRequestFactory]가 HTTP/1.1 전용이라는 점이 여기서는 필수 조건이다
     * (APP-217).** heymoa-ai는 uvicorn(h11)이라 HTTP/2를 못 받는데, JDK `HttpClient`의 기본값은
     * HTTP/2여서 평문 대상에 h2c 업그레이드를 시도하며 **요청 본문을 빠뜨린다.** 이 경로가 무사한
     * 것은 설계가 아니라 우연이므로, factory를 바꿀 일이 생기면
     * [com.heymoa.analysis.infra.ai.HeymoaAiClientConfig]처럼 HTTP/1.1을 명시해야 한다.
     * 되돌리면 [AgentChatSseClientIT]가 깨진다 — `MockWebServer`가 실제 소켓을 쓴다.
     */
    private fun sseRequestFactory(): ClientHttpRequestFactory = SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(CONNECT_TIMEOUT_MS)
        // SSE는 이벤트 사이 간격이 있으므로 일반 REST보다 긴 read timeout. 무한 정지(스레드 점유)는 방지.
        setReadTimeout(READ_TIMEOUT_MS)
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
        private const val EVENT_ERROR = "error"
        private const val CONNECT_TIMEOUT_MS = 5_000
        internal const val READ_TIMEOUT_MS = 60_000
    }
}
