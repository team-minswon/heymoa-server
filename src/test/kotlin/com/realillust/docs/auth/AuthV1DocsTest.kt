package com.realillust.docs.auth

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.auth.application.dto.RefreshResult
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.docs.support.AbstractDocsTest
import com.realillust.docs.support.dsl.appErrorFields
import com.realillust.docs.support.dsl.appSuccessFields
import com.realillust.docs.support.dsl.numberField
import com.realillust.docs.support.dsl.objectField
import com.realillust.docs.support.dsl.stringField
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AuthV1DocsTest : AbstractDocsTest() {

    @Test
    fun `세션 토큰 갱신 성공 응답을 문서화한다`() {
        every { refreshSessionTokensService(any()) } returns RefreshResult(
            accessToken = "access.jwt.token",
            accessTokenExpiresInSeconds = 1800,
            refreshToken = "rotated-refresh-token",
            refreshTokenMaxAgeSeconds = 2_592_000,
        )
        every { authCookieWriter.createAccessTokenCookie("access.jwt.token") } returns
            cookie("access_token", "access.jwt.token")
        every { authCookieWriter.createRefreshTokenCookie("rotated-refresh-token") } returns
            cookie("refresh_token", "rotated-refresh-token")

        mockMvc.perform(
            post("/v1/auth/refresh")
                .header(HttpHeaders.USER_AGENT, "Mozilla/5.0")
                .cookie(jakarta.servlet.http.Cookie("refresh_token", "raw-refresh-token"))
                .accept(org.springframework.http.MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "auth-refresh-success",
                    ResourceSnippetParameters.builder()
                        .tag("Auth")
                        .summary("세션 토큰 갱신")
                        .description("refresh token cookie를 사용해 access token과 refresh token을 회전합니다.")
                        .requestHeaders(
                            headerWithName(HttpHeaders.USER_AGENT).description("클라이언트 User-Agent").optional(),
                        )
                        .responseHeaders(headerWithName(HttpHeaders.SET_COOKIE).description("갱신된 인증 cookie"))
                        .responseSchema(Schema("AuthTokenResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "토큰 응답"),
                                stringField("data.accessToken", "새 access token"),
                                stringField("data.tokenType", "토큰 타입"),
                                numberField("data.expiresIn", "access token 만료까지 남은 초"),
                                org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath("data.user")
                                    .type(org.springframework.restdocs.payload.JsonFieldType.NULL)
                                    .description("refresh 응답에서는 null"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `세션 토큰 갱신 실패 응답을 문서화한다`() {
        every { refreshSessionTokensService(any()) } throws RefreshTokenMissingException()

        mockMvc.perform(
            post("/v1/auth/refresh")
                .accept(org.springframework.http.MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andDo(
                document(
                    "auth-refresh-missing-token",
                    ResourceSnippetParameters.builder()
                        .tag("Auth")
                        .summary("세션 토큰 갱신 실패")
                        .description("refresh token cookie가 없거나 세션을 찾을 수 없으면 실패합니다.")
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.REFRESH_TOKEN_MISSING)),
                ),
            )
    }

    @Test
    fun `로그아웃 성공 응답을 문서화한다`() {
        every { logoutSessionService(any()) } just Runs
        every { authCookieWriter.createExpiredAccessTokenCookie() } returns expiredCookie("access_token")
        every { authCookieWriter.createExpiredRefreshTokenCookie() } returns expiredCookie("refresh_token")

        mockMvc.perform(
            post("/v1/auth/logout")
                .cookie(jakarta.servlet.http.Cookie("refresh_token", "raw-refresh-token"))
                .accept(org.springframework.http.MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "auth-logout-success",
                    ResourceSnippetParameters.builder()
                        .tag("Auth")
                        .summary("로그아웃")
                        .description("현재 refresh session을 폐기하고 인증 cookie를 만료합니다.")
                        .responseHeaders(headerWithName(HttpHeaders.SET_COOKIE).description("만료된 인증 cookie"))
                        .responseSchema(Schema("AppUnitResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath("data")
                                    .type(org.springframework.restdocs.payload.JsonFieldType.NULL)
                                    .description("반환 데이터 없음"),
                            ),
                        ),
                ),
            )
    }

    private fun cookie(name: String, value: String): ResponseCookie = ResponseCookie.from(name, value)
        .httpOnly(true)
        .path("/")
        .sameSite("Lax")
        .build()

    private fun expiredCookie(name: String): ResponseCookie = ResponseCookie.from(name, "")
        .httpOnly(true)
        .path("/")
        .maxAge(0)
        .sameSite("Lax")
        .build()
}
