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
 * Google 로그인이 **Google 에 직접 거는 두 호출**에 우리 타임아웃을 물립니다.
 *
 * `oauth2Login` 은 브라우저 리다이렉트만 하는 것이 아닙니다. 콜백을 받은 스레드가 그 안에서
 * Google 로 **나가는 요청을 두 번** 냅니다 — 인가 코드를 토큰으로 바꾸고(token endpoint),
 * 그 토큰으로 사용자 정보를 읽습니다(userinfo). 둘 다 `permitAll` 경로이고 톰캣 스레드에서
 * 돕니다.
 *
 * ## 왜 기본값으로는 안 되나
 *
 * Spring Security 의 기본 클라이언트 둘은 **상한이 없습니다.** 바이트코드로 확인한 모양입니다.
 *
 * | 나가는 호출 | 기본 클라이언트 | 타임아웃 |
 * |---|---|---|
 * | ID 토큰 검증용 JWK | `NimbusJwtDecoder$RestTemplateWithDefaultTimeouts` | **있음** |
 * | token endpoint | `RestClient.builder().build()` | 없음 |
 * | userinfo | `RestTemplate()` | 없음 |
 *
 * JWK 쪽만 상한을 가진 것이 힌트입니다 — 나머지 둘은 애플리케이션이 채워야 하는 자리입니다.
 *
 * **우리 설정이 저절로 닿지도 않습니다.** 둘 다 주입된 빈이 아니라 **`static` 생성자**로
 * 클라이언트를 만들어서, `spring.http.clients.*`(`connect-timeout: 3s`·`read-timeout: 10s`)도
 * `imperative.factory: jdk` 못박기도 지나갑니다. 즉 클래스패스에 있는 Apache HttpClient 5 가
 * 자동탐지 1순위로 잡히고 그 기본값이 적용됩니다 — `application.yml` 이 그 함정을 알고
 * 못박아 둔 바로 그 자리인데, **그 못이 여기엔 안 박힙니다.**
 *
 * 그래서 **주입 빌더로 다시 만들어 끼웁니다.** 타임아웃 값을 여기 새로 적지 않는 것이
 * 요점입니다 — 나가는 호출의 상한은 `spring.http.clients.*` 한 곳에서만 정합니다.
 *
 * ## 컨버터를 같이 옮깁니다
 *
 * `setRestClient` 는 클라이언트를 **통째로** 갈아 끼우므로 Security 가 자기 것에 심어 둔
 * 컨버터와 오류 핸들러가 같이 사라집니다. 그것이 빠지면 토큰 응답을 못 읽습니다 —
 * 컴파일도 검사도 통과한 채로 **로그인만 깨집니다.** 그래서 같은 둘을 여기서 다시 심고,
 * `OAuth2LoginHttpClientConfigIT` 가 성공 응답을 실제로 파싱해 그 침묵을 깹니다.
 *
 * ## userinfo 에는 인터셉터를 손으로 겁니다
 *
 * 공통 경계 로그·`outbound.calls` 계측은 `RestClientCustomizer` 로 주입 `RestClient.Builder`
 * 에만 걸립니다. 토큰 교환은 그 빌더를 쓰니 저절로 덮이지만 userinfo 는 `RestTemplate` 이라
 * 아무것도 안 걸립니다 — 실패하면 로그 0줄, 실패율도 0 으로 보입니다. 나가는 호출은 경계를
 * 반드시 남긴다는 규칙(rule `logging`)이 여기도 적용됩니다.
 *
 * ## 이 빈들이 어떻게 쓰이나
 *
 * `SecurityConfig` 의 DSL 을 안 건드립니다. `OAuth2LoginConfigurer` 가 `getBeanOrNull` 로
 * 타입을 보고 컨텍스트에서 집어 갑니다 — 제네릭까지 맞아야 하므로 반환 타입을 좁히지 않습니다.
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

    /**
     * 구글은 `openid` 스코프라 OIDC 경로를 탑니다. 여기서 위임을 안 걸면 [OidcUserService] 가
     * **자기 안에서 기본 [DefaultOAuth2UserService] 를 새로 만들어** 상한 없는 호출로 돌아갑니다.
     */
    @Bean
    fun oidcUserService(
        oauth2UserService: OAuth2UserService<OAuth2UserRequest, OAuth2User>,
    ): OAuth2UserService<OidcUserRequest, OidcUser> =
        OidcUserService().apply { setOauth2UserService(oauth2UserService) }
}
