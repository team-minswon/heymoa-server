package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.analysis.infra.ai.AnalysisProperties
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

/**
 * heymoa-ai의 중단된 도구 실행(LangGraph interrupt)을 재개한다. SSE가 아닌 일반 POST라
 * [AgentChatSseClient]와 분리한다. base-url은 analysis와 동일 서비스라 AnalysisProperties.ai를 공유한다.
 *
 * request factory는 [com.heymoa.analysis.infra.ai.HeymoaAiClientConfig]가 준다. **평문 heymoa-ai를
 * 부르므로 HTTP/1.1로 고정해야 하고**, 안 그러면 요청 본문이 유실된다 (APP-217 — 이유는 그 클래스에
 * 적혀 있다). 타임아웃(`spring.http.client.connect-timeout/read-timeout`, 3s/10s)도 그 factory가
 * 갖고 있다. 스트림용 [AgentChatSseClient]만 이벤트 간격 때문에 자체 factory로 read timeout을 늘려 쓴다.
 */
@Component
class AgentChatApprovalClient(
    restClientBuilder: RestClient.Builder,
    properties: AnalysisProperties,
    heymoaAiRequestFactory: ClientHttpRequestFactory,
) {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(heymoaAiRequestFactory)
        .build()

    /**
     * 재개 성공(2xx)이면 true, AI가 대기 중 approval을 모르면(404 — 승인 대기 타임아웃 포함) false.
     * 그 외 오류는 [AgentChatStreamException] — 스트림 오류와 같은 성격(500)으로 매핑된다.
     */
    fun resolve(chatId: String, approvalId: String, decision: String): Boolean = requireNotNull(
        restClient.post()
            .uri("/internal/v1/agent-chats/{chatId}/approvals/{approvalId}", chatId, approvalId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(mapOf("decision" to decision))
            .exchange { _, response ->
                when {
                    response.statusCode.is2xxSuccessful -> true
                    response.statusCode == HttpStatus.NOT_FOUND -> false
                    else -> throw AgentChatStreamException("heymoa-ai 승인 재개가 ${response.statusCode} 로 실패했습니다.")
                }
            },
    )
}
