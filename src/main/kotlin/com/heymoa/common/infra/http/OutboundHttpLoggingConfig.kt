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
 * `OAuthTokenClient`.
 *
 * **주입된 `RestClient.Builder`를 쓰는 클라이언트만 걸립니다.**
 * `ElevenLabsRealtimeTranscriptionClient`는 WebSocket이고 자체 로거를 갖고 있습니다. Google
 * 로그인의 토큰 교환·userinfo 조회는 Spring Security가 자체 HTTP 클라이언트로 하므로 여기
 * 안 걸립니다 — 그 왕복은 여전히 0줄입니다.
 */
@Configuration
class OutboundHttpLoggingConfig {
    @Bean
    fun outboundHttpLoggingCustomizer(interceptor: OutboundHttpLoggingInterceptor): RestClientCustomizer =
        RestClientCustomizer { builder: RestClient.Builder ->
            builder.requestInterceptor(interceptor)
        }
}
