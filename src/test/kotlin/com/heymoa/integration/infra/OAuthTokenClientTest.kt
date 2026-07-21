package com.heymoa.integration.infra

import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.integrationProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.containsString
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.web.client.RestClient

class OAuthTokenClientTest :
    DescribeSpec({
        val properties = integrationProperties()

        fun clientWith(): Pair<OAuthTokenClient, MockRestServiceServer> {
            val builder = RestClient.builder()
            val server = MockRestServiceServer.bindTo(builder).build()
            return OAuthTokenClient(builder, properties) to server
        }

        describe("exchangeAuthorizationCode는") {
            it("token endpoint로 authorization_code grant를 보내고 응답을 파싱한다") {
                val (client, server) = clientWith()
                server.expect(requestTo("https://linear.test/oauth/token"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().string(containsString("grant_type=authorization_code")))
                    .andExpect(content().string(containsString("code=auth-code")))
                    .andRespond(
                        withStatus(HttpStatus.OK)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(
                                """{"access_token":"at-1","refresh_token":"rt-1","expires_in":3600,"scope":"read"}""",
                            ),
                    )

                val response = client.exchangeAuthorizationCode(ToolProvider.LINEAR, "auth-code")

                response.accessToken shouldBe "at-1"
                response.refreshToken shouldBe "rt-1"
                response.expiresInSeconds shouldBe 3600L
                server.verify()
            }
        }

        describe("refreshAccessToken은") {
            it("refresh_token grant를 보낸다") {
                val (client, server) = clientWith()
                server.expect(requestTo("https://linear.test/oauth/token"))
                    .andExpect(content().string(containsString("grant_type=refresh_token")))
                    .andExpect(content().string(containsString("refresh_token=rt-old")))
                    .andRespond(
                        withStatus(HttpStatus.OK)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("""{"access_token":"at-new","expires_in":3600}"""),
                    )

                client.refreshAccessToken(ToolProvider.LINEAR, "rt-old").accessToken shouldBe "at-new"
                server.verify()
            }
        }

        describe("provider가 오류를 반환하면") {
            it("OAuthExchangeException을 던진다") {
                val (client, server) = clientWith()
                server.expect(requestTo("https://linear.test/oauth/token"))
                    .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("""{"error":"invalid_grant"}"""))

                shouldThrow<OAuthExchangeException> { client.exchangeAuthorizationCode(ToolProvider.LINEAR, "bad") }
            }
        }
    })
