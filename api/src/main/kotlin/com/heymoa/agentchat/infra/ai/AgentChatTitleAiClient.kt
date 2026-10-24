package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.AgentChatTitlePort
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

/**
 * heymoa-ai 에 대화 제목 하나를 묻는다(APP-1431) — `POST /internal/v1/agent-chats/titles`. 대화·사용자 id 는 안 보낸다. 질문과 답변
 * 앞부분만이다. 호출 방식(빌더·HTTP/1.1·base-url)은 턴 시작([AgentChatAiClient])과 같다.
 *
 * 차단기를 안 건다. 큐 소비자가 부르는 배경 작업이라 실패는 재배달로 흡수되고, 채팅 차단기와 합치면 제목 실패가 채팅을 끊는다.
 */
@Component
class AgentChatTitleAiClient(restClientBuilder: RestClient.Builder, properties: AnalysisProperties) :
    AgentChatTitlePort {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(
            // HTTP/1.1 전용이 필수다 — 이유는 [AgentChatAiClient] 의 requestFactory
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(CONNECT_TIMEOUT_MS)
                // 모델 한 번을 기다린다. 큐 visibility 안에 끝나야 한다
                setReadTimeout(READ_TIMEOUT_MS)
            },
        )
        .build()

    override fun generate(question: String, answer: String): String? = restClient.post()
        .uri("/internal/v1/agent-chats/titles")
        .contentType(MediaType.APPLICATION_JSON)
        .body(TitleRequest(question, answer))
        .exchange { _, response ->
            when {
                response.statusCode.is2xxSuccessful -> response.bodyTo(TitleResponse::class.java)?.title

                // 짓지 못했다는 답이다. 다시 물어도 같다
                response.statusCode.value() == HttpStatus.UNPROCESSABLE_ENTITY.value() -> null

                else -> throw IllegalStateException("heymoa-ai 제목 요청 실패: ${response.statusCode}")
            }
        }

    private data class TitleRequest(val question: String, val answer: String)

    private data class TitleResponse(val title: String? = null)

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 20_000
    }
}
