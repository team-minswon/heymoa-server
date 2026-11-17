package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.common.infra.http.OutboundHttpLoggingInterceptor
import org.springframework.boot.restclient.RestTemplateBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.converter.FormHttpMessageConverter
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.client.RestClient

/**
 * Spring Security 의 Google 토큰 교환(`RestClient.builder()`)과 userinfo(`RestTemplate()`) 기본 클라이언트는 `static` 으로 만들어져
 * 타임아웃이 없고 `spring.http.clients.*` 도 닿지 않습니다. 그래서 주입 빌더로 다시 만들어 끼웁니다.
 * `setRestClient` 는 Security 가 심은 컨버터·오류 핸들러를 같이 없애므로 다시 심습니다(`OAuth2LoginHttpClientConfigIT`).
 * userinfo 는 `RestTemplate` 이라 공통 인터셉터를 손으로 겁니다. `OAuth2LoginConfigurer` 가 `getBeanOrNull` 로 제네릭까지 맞춰 집으므로 반환 타입을 좁히지
 * 않습니다.
 */
@Configuration
class OAuth2LoginHttpClientConfig {
    @Bean
    fun oauth2AccessTokenResponseClient(
        builder: RestClient.Builder,
    ): OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> =
        RestClientAuthorizationCodeTokenResponseClient().apply {
            setRestClient(
                builder.clone()
                    .configureMessageConverters {
                        it.addCustomConverter(FormHttpMessageConverter())
                        it.addCustomConverter(OAuth2AccessTokenResponseHttpMessageConverter())
                    }
                    .defaultStatusHandler(OAuth2ErrorResponseErrorHandler())
                    .build(),
            )
        }

    @Bean
    fun oauth2UserService(
        builder: RestTemplateBuilder,
        outboundLogging: OutboundHttpLoggingInterceptor,
    ): OAuth2UserService<OAuth2UserRequest, OAuth2User> = DefaultOAuth2UserService().apply {
        setRestOperations(
            builder
                .additionalInterceptors(outboundLogging)
                .errorHandler(OAuth2ErrorResponseErrorHandler())
                .build(),
        )
    }

    /** 위임을 안 걸면 [OidcUserService] 가 자기 안에서 기본 [DefaultOAuth2UserService] 를 새로 만들어 상한 없는 호출로 돌아갑니다. */
    @Bean
    fun oidcUserService(
        oauth2UserService: OAuth2UserService<OAuth2UserRequest, OAuth2User>,
    ): OAuth2UserService<OidcUserRequest, OidcUser> =
        OidcUserService().apply { setOauth2UserService(oauth2UserService) }
}
