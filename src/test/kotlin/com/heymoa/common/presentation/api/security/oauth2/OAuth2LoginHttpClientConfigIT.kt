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

class OAuth2LoginHttpClientConfigIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    /** Security 기본 토큰 클라이언트는 `static` `RestClient.builder()` 라 상한이 없어, 기본값이면 이 검사가 끝나지 않습니다. */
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
            .withUserConfiguration(OutboundHttpLoggingConfig::class.java, OAuth2LoginHttpClientConfig::class.java)
            .withBean(SimpleMeterRegistry::class.java)
            .withBean(OutboundCallMetrics::class.java)
            .withBean(OutboundHttpLoggingInterceptor::class.java)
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
