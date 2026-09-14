package com.heymoa.auth.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.dto.RefreshTokensResult
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant

@WebMvcTest(AuthController::class)
@Import(AuthCookieWriter::class)
class AuthControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var refreshTokensService: RefreshTokensService

    @MockkBean
    private lateinit var logoutService: LogoutService

    @Test
    fun `리프레시 토큰으로 토큰을 갱신한다`() {
        every {
            refreshTokensService(
                RefreshTokensCommand(
                    refreshToken = DocsFixtures.REFRESH_TOKEN,
                    ipAddress = "203.0.113.10",
                    userAgent = "Heymoa Docs Client",
                ),
            )
        } returns RefreshTokensResult(
            accessToken = DocsFixtures.ACCESS_TOKEN,
            refreshToken = DocsFixtures.REFRESH_TOKEN,
            refreshTokenExpiresAt = Instant.now().plus(Duration.ofDays(30)),
        )

        mockMvc.perform(
            post("/v1/auth/refresh")
                .cookie(Cookie("refresh_token", DocsFixtures.REFRESH_TOKEN))
                .header(HttpHeaders.COOKIE, "refresh_token=${DocsFixtures.REFRESH_TOKEN}")
                .header(HttpHeaders.USER_AGENT, "Heymoa Docs Client")
                .header("X-Forwarded-For", "203.0.113.10, 10.0.0.1")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.message").value("토큰이 갱신되었습니다."))
            .andExpect(jsonPath("$.error").isEmpty)
            .andExpect { result ->
                assertThat(result.response.getHeaders(HttpHeaders.SET_COOKIE))
                    .anyMatch { it.startsWith("access_token=${DocsFixtures.ACCESS_TOKEN}") }
                    // 값은 요청 쿠키 그대로다. 갱신은 Max-Age 만 민다 (APP-624).
                    .anyMatch { it.startsWith("refresh_token=${DocsFixtures.REFRESH_TOKEN}") }
            }
            .andDo(
                document(
                    identifier = "refreshTokens_Success",
                    resourceDetails = resourceDetails()
                        .tag("Auth")
                        .summary("토큰 갱신")
                        .description("리프레시 토큰 쿠키로 access token과 refresh token을 갱신한다.")
                        .responseSchema(Schema("RefreshTokensResponse")),
                    snippets = arrayOf(
                        requestHeaders(
                            headerWithName(HttpHeaders.COOKIE)
                                .description("refresh_token 쿠키")
                                .optional(),
                            headerWithName(HttpHeaders.USER_AGENT)
                                .description("클라이언트 User-Agent")
                                .optional(),
                            headerWithName("X-Forwarded-For")
                                .description("프록시가 전달한 클라이언트 IP 목록")
                                .optional(),
                        ),
                        responseHeaders(
                            headerWithName(HttpHeaders.SET_COOKIE)
                                .description("갱신된 access_token 및 refresh_token HttpOnly 쿠키"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.message")
                                    .description("처리 결과 메시지")
                                    .docsField(JsonFieldType.STRING, example = "토큰이 갱신되었습니다."),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            refreshTokensService(
                RefreshTokensCommand(DocsFixtures.REFRESH_TOKEN, "203.0.113.10", "Heymoa Docs Client"),
            )
        }
    }

    @Test
    fun `리프레시 토큰이 유효하지 않으면 인증 실패를 응답한다`() {
        every { refreshTokensService(any()) } throws InvalidRefreshTokenException()

        mockMvc.perform(
            post("/v1/auth/refresh")
                .cookie(Cookie("refresh_token", DocsFixtures.REFRESH_TOKEN))
                .header(HttpHeaders.COOKIE, "refresh_token=${DocsFixtures.REFRESH_TOKEN}")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty)
            .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"))
            .andDo(
                document(
                    identifier = "refreshTokens_InvalidRefreshTokenException",
                    resourceDetails = resourceDetails()
                        .tag("Auth")
                        .summary("토큰 갱신")
                        .description("리프레시 토큰 쿠키로 access token과 refresh token을 갱신한다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestHeaders(
                            headerWithName(HttpHeaders.COOKIE)
                                .description("refresh_token 쿠키")
                                .optional(),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { refreshTokensService(any()) }
    }

    @Test
    fun `로그아웃하고 인증 쿠키를 만료시킨다`() {
        every { logoutService(LogoutCommand(DocsFixtures.REFRESH_TOKEN)) } just runs

        mockMvc.perform(
            post("/v1/auth/logout")
                .cookie(Cookie("refresh_token", DocsFixtures.REFRESH_TOKEN))
                .header(HttpHeaders.COOKIE, "refresh_token=${DocsFixtures.REFRESH_TOKEN}")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.message").value("성공적으로 로그아웃했습니다."))
            .andExpect(jsonPath("$.error").isEmpty)
            .andExpect { result ->
                assertThat(result.response.getHeaders(HttpHeaders.SET_COOKIE))
                    .anyMatch { it.startsWith("access_token=") && it.contains("Max-Age=0") }
                    .anyMatch { it.startsWith("refresh_token=") && it.contains("Max-Age=0") }
            }
            .andDo(
                document(
                    identifier = "logout_Success",
                    resourceDetails = resourceDetails()
                        .tag("Auth")
                        .summary("로그아웃")
                        .description("현재 세션을 폐기하고 access token과 refresh token 쿠키를 만료시킨다.")
                        .responseSchema(Schema("LogoutResponse")),
                    snippets = arrayOf(
                        requestHeaders(
                            headerWithName(HttpHeaders.COOKIE)
                                .description("refresh_token 쿠키")
                                .optional(),
                        ),
                        responseHeaders(
                            headerWithName(HttpHeaders.SET_COOKIE)
                                .description("만료된 access_token 및 refresh_token HttpOnly 쿠키"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.message")
                                    .description("처리 결과 메시지")
                                    .docsField(JsonFieldType.STRING, example = "성공적으로 로그아웃했습니다."),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { logoutService(LogoutCommand(DocsFixtures.REFRESH_TOKEN)) }
    }
}
