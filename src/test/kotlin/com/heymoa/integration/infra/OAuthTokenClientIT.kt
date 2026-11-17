package com.heymoa.integration.infra

import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.integrationProperties
import com.heymoa.shared.domain.ToolProvider
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient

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

        assertThat(server.takeRequest().body.readUtf8()).contains("code=bad").contains("client_id=linear-client")
    }

    @Test
    fun `provider가 본문 없이 200을 주면 OAuthExchangeException으로 감싼다`() {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json"))

        assertThatThrownBy { client().exchangeAuthorizationCode(ToolProvider.LINEAR, "auth-code") }
            .isInstanceOf(OAuthExchangeException::class.java)

        assertThat(server.takeRequest().body.readUtf8()).contains("code=auth-code")
    }
}
