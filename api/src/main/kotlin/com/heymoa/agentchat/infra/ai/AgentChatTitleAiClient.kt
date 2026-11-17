package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.AgentChatTitlePort
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

@Component
class AgentChatTitleAiClient(restClientBuilder: RestClient.Builder, properties: AnalysisProperties) :
    AgentChatTitlePort {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(
            // HTTP/1.1 전용이 필수입니다. 이유는 [AgentChatAiClient] 의 requestFactory 에 있습니다
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(CONNECT_TIMEOUT_MS)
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
