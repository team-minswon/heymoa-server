package com.heymoa.common.infra.http

import org.springframework.boot.restclient.RestClientCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

/**
 * 로깅 인터셉터를 auto-config된 `RestClient.Builder`에 걸어, 그것을 주입받는 모든 외부
 * 클라이언트가 자동으로 덮이게 합니다.
 *
 * 지금 걸리는 것 — `HeymoaAiApi`(선언형), `PyannoteApi`(선언형), `AgentChatAiClient`,
 * `OAuthTokenClient`, 그리고 Google 로그인의 토큰 교환(`OAuth2LoginHttpClientConfig` 가
 * 주입 빌더로 다시 만듭니다).
 *
 * **주입된 `RestClient.Builder`를 쓰는 클라이언트만 걸립니다.** Google 로그인의 userinfo 는
 * `RestTemplate` 이라 `OAuth2LoginHttpClientConfig` 가 같은 인터셉터를 손으로 겁니다.
 * `ElevenLabsRealtimeTranscriptionClient`는 WebSocket이고 자체 로거를 갖고 있습니다.
 */
@Configuration
class OutboundHttpLoggingConfig {
    @Bean
    fun outboundHttpLoggingCustomizer(interceptor: OutboundHttpLoggingInterceptor): RestClientCustomizer =
        RestClientCustomizer { builder: RestClient.Builder ->
            builder.requestInterceptor(interceptor)
        }
}
