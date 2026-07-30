package com.heymoa.common.infra.http

import org.springframework.boot.web.client.RestClientCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

/**
 * 로깅 인터셉터를 auto-config된 `RestClient.Builder`에 걸어, 그것을 주입받는 모든 외부
 * 클라이언트가 자동으로 덮이게 합니다.
 *
 * 지금 걸리는 것 — `HeymoaAiApi`(선언형), `AgentChatSseClient`, `AgentChatApprovalClient`,
 * `OAuthTokenClient`. `ElevenLabsRealtimeTranscriptionClient`는 WebSocket이라 여기 안 걸리고
 * 자체 로거를 갖고 있습니다.
 */
@Configuration
class OutboundHttpLoggingConfig {
    @Bean
    fun outboundHttpLoggingCustomizer(interceptor: OutboundHttpLoggingInterceptor): RestClientCustomizer =
        RestClientCustomizer { builder: RestClient.Builder ->
            builder.requestInterceptor(interceptor)
        }
}
