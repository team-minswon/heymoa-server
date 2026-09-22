package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.common.infra.http.OutboundHttpLoggingConfig
import com.heymoa.common.infra.http.OutboundHttpLoggingInterceptor
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration
import org.springframework.boot.restclient.autoconfigure.RestTemplateAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse
import org.springframework.security.oauth2.core.user.OAuth2User
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

/**
 * Google 로그인의 **token endpoint 호출**을 실제 소켓으로 확인한다.
 *
 * 두 가지가 같이 걸린다. 클라이언트를 갈아 끼우는 목적은 **상한을 물리는 것**이고, 갈아
 * 끼우는 순간 Security 가 심어 둔 **컨버터와 오류 핸들러가 같이 사라진다.** 뒤쪽을 빠뜨리면
 * 컴파일도 ktlint 도 통과한 채로 **로그인만 깨진다** — 그래서 두 검사를 한 파일에 둔다.
 *
 * DB 가 필요 없어 `AbstractIntegrationTest` 를 상속하지 않는다.
 */
class OAuth2LoginHttpClientConfigIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    /**
     * 기본값으로 두면 이 검사가 **끝나지 않는다.** Security 의 기본 토큰 클라이언트는
     * `RestClient.builder()` 를 `static` 으로 불러 상한 없이 만들고, 그 자리는 `permitAll`
     * 경로의 톰캣 스레드다.
     */
    @Test
    fun `토큰 교환이 상대의 침묵에 매달리지 않는다`() {
        server.enqueue(MockResponse().setHeadersDelay(5, TimeUnit.SECONDS))

        runWithTokenClient { client ->
            val elapsed = measureTimeMillis {
                assertThatThrownBy { client.getTokenResponse(grantRequest()) }.isNotNull()
            }
            assertThat(elapsed).isLessThan(3_000)
        }
    }

    /** 컨버터를 같이 안 옮기면 여기서 빨개진다 — 상태는 200 인데 본문을 못 읽는다. */
    @Test
    fun `토큰 응답을 그대로 읽는다 — 클라이언트를 갈아 끼우며 컨버터를 잃지 않았다`() {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"access_token":"at-1","token_type":"Bearer","expires_in":3600}"""),
        )

        runWithTokenClient { client ->
            val response = client.getTokenResponse(grantRequest())

            assertThat(response.accessToken.tokenValue).isEqualTo("at-1")
        }
    }

    /**
     * userinfo 는 `RestTemplate` 이라 공통 인터셉터가 **저절로 안 걸린다.** 손으로 안 걸면
     * 그 왕복은 로그 0줄에 실패율 0 으로 보인다 — 여기서 실제로 세어지는지 본다.
     */
    @Test
    fun `userinfo 조회도 나가는 호출로 세어진다`() {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody("""{"sub":"u-1","name":"n"}"""),
        )

        runInContext { context ->
            @Suppress("UNCHECKED_CAST")
            val userService = context.getBean("oauth2UserService") as OAuth2UserService<OAuth2UserRequest, OAuth2User>
            val token =
                OAuth2AccessToken(
                    OAuth2AccessToken.TokenType.BEARER,
                    "at-1",
                    Instant.now(),
                    Instant.now().plusSeconds(60),
                )

            userService.loadUser(OAuth2UserRequest(registration(), token))

            val counted = context.getBean(SimpleMeterRegistry::class.java)
                .find("outbound.calls").tag("outcome", "success").counter()?.count()
            assertThat(counted).isEqualTo(1.0)
        }
    }

    private fun runWithTokenClient(
        assertions: (OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest>) -> Unit,
    ) {
        runInContext { context ->
            @Suppress("UNCHECKED_CAST")
            assertions(
                context.getBean(OAuth2AccessTokenResponseClient::class.java)
                    as OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest>,
            )
        }
    }

    private fun runInContext(block: (org.springframework.context.ApplicationContext) -> Unit) {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    HttpClientAutoConfiguration::class.java,
                    ImperativeHttpClientAutoConfiguration::class.java,
                    RestClientAutoConfiguration::class.java,
                    RestTemplateAutoConfiguration::class.java,
                ),
            )
            // 운영과 같이 공통 인터셉터가 걸린 채로 본다 -- 인터셉터가 상태 줄을 먼저 읽으므로
            // 타임아웃이 나는 자리가 그 안이다
            .withUserConfiguration(OutboundHttpLoggingConfig::class.java, OAuth2LoginHttpClientConfig::class.java)
            .withBean(SimpleMeterRegistry::class.java)
            .withBean(OutboundCallMetrics::class.java)
            .withBean(OutboundHttpLoggingInterceptor::class.java)
            // 운영과 같은 키로 건다. 값을 검사 쪽에서 새로 정하면 **설정이 닿는지**가 아니라
            // 「내가 여기 적은 값이 먹는지」를 보게 된다.
            .withPropertyValues(
                "spring.http.clients.connect-timeout=1s",
                "spring.http.clients.read-timeout=1s",
                "spring.http.clients.imperative.factory=jdk",
            )
            .run { context -> block(context) }
    }

    private fun registration(): ClientRegistration = ClientRegistration.withRegistrationId("google")
        .clientId("client-id")
        .clientSecret("client-secret")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(REDIRECT_URI)
        .authorizationUri("https://example.test/authorize")
        .tokenUri(server.url("/token").toString())
        .userInfoUri(server.url("/userinfo").toString())
        .userNameAttributeName("sub")
        .build()

    private fun grantRequest(): OAuth2AuthorizationCodeGrantRequest {
        val registration = registration()
        val exchange = OAuth2AuthorizationExchange(
            OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://example.test/authorize")
                .clientId("client-id")
                .redirectUri(REDIRECT_URI)
                .build(),
            OAuth2AuthorizationResponse.success("auth-code").redirectUri(REDIRECT_URI).build(),
        )
        return OAuth2AuthorizationCodeGrantRequest(registration, exchange)
    }

    private companion object {
        const val REDIRECT_URI = "https://example.test/callback"
    }
}
