package com.heymoa.integration.infra

import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.integrationProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient

/**
 * provider OAuth2 토큰 교환을 **실제 소켓**으로 검증한다.
 *
 * `MockRestServiceServer`는 `ClientHttpRequestFactory`를 목으로 갈아끼워 소켓을 안 타므로
 * HTTP 버전 협상·커넥션·실제 form 인코딩을 원리적으로 못 본다. APP-217이 그래서 프로덕션까지
 * 갔다 — h2c 업그레이드로 첫 요청 본문이 사라졌는데 테스트는 초록이었다.
 *
 * 응답만 enqueue하고 넘어가지 않는다. `takeRequest()`로 **실제로 도착한 요청**을 단언해야
 * 본문 유실이 잡힌다.
 */
class OAuthTokenClientIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun client(): OAuthTokenClient = OAuthTokenClient(
        RestClient.builder(),
        integrationProperties(linearTokenUri = server.url("/oauth/token").toString()),
    )

    private fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body),
        )
    }

    @Test
    fun `authorization_code grant를 form으로 실어 보내고 응답을 파싱한다`() {
        enqueueJson("""{"access_token":"at-1","refresh_token":"rt-1","expires_in":3600,"scope":"read"}""")

        val response = client().exchangeAuthorizationCode(ToolProvider.LINEAR, "auth-code")

        assertThat(response.accessToken).isEqualTo("at-1")
        assertThat(response.refreshToken).isEqualTo("rt-1")
        assertThat(response.expiresInSeconds).isEqualTo(3600L)

        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/oauth/token")
        assertThat(recorded.getHeader("Content-Type")).contains("application/x-www-form-urlencoded")
        val body = recorded.body.readUtf8()
        assertThat(body)
            .contains("grant_type=authorization_code")
            .contains("code=auth-code")
            .contains("client_id=linear-client")
            .contains("client_secret=linear-secret")
    }

    @Test
    fun `refresh_token grant를 form으로 실어 보낸다`() {
        enqueueJson("""{"access_token":"at-new","expires_in":3600}""")

        assertThat(client().refreshAccessToken(ToolProvider.LINEAR, "rt-old").accessToken)
            .isEqualTo("at-new")

        val body = server.takeRequest().body.readUtf8()
        assertThat(body).contains("grant_type=refresh_token").contains("refresh_token=rt-old")
    }

    @Test
    fun `provider가 4xx를 주면 OAuthExchangeException으로 감싼다`() {
        enqueueJson("""{"error":"invalid_grant"}""", code = 400)

        assertThatThrownBy { client().exchangeAuthorizationCode(ToolProvider.LINEAR, "bad") }
            .isInstanceOf(OAuthExchangeException::class.java)
    }

    @Test
    fun `provider가 본문 없이 200을 주면 OAuthExchangeException으로 감싼다`() {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json"))

        assertThatThrownBy { client().exchangeAuthorizationCode(ToolProvider.LINEAR, "auth-code") }
            .isInstanceOf(OAuthExchangeException::class.java)
    }
}
