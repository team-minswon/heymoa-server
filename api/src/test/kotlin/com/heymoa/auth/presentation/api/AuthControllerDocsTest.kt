package com.heymoa.auth.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.GetAuthSessionService
import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.AuthSessionResult
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.dto.RefreshTokensResult
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.presentation.api.dto.AuthSessionState
import com.heymoa.shared.domain.Language
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration

class AuthControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getAuthSessionService: GetAuthSessionService

    @Test
    fun `세션 읽기 응답의 세 상태를 문서화합니다`() {
        val user = CurrentUserInfoProjection(DocsFixtures.MEMBER_ID, "문서 사용자", "user@example.com", null, Language.EN)
        for ((state, result) in listOf(
            AuthSessionState.AUTHENTICATED to AuthSessionResult.Authenticated(user),
            AuthSessionState.ANONYMOUS to AuthSessionResult.Anonymous,
            AuthSessionState.REFRESH_REQUIRED to AuthSessionResult.RefreshRequired,
        )) {
            every { getAuthSessionService(any(), any()) } returns result
            mockMvc.perform(get("/v1/auth/session").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.state").value(state.value))
                .andDo(
                    document(
                        identifier = "getAuthSession_${state.name}",
                        resourceDetails = resourceDetails().tag("Auth").summary("로그인 세션 상태 조회")
                            .description(
                                "access 쿠키를 검증합니다. refresh_required는 refresh 쿠키 존재 후보이며 인증 권한이 아닙니다. " +
                                    "읽기 요청은 토큰을 갱신하지 않습니다.",
                            )
                            .responseSchema(Schema("AuthSessionResponse")),
                        snippets = arrayOf(
                            responseHeaders(headerWithName(HttpHeaders.CACHE_CONTROL).description("개인정보 응답 캐시 금지")),
                            responseFields(
                                *AppResponseDocumentation.successResponseFields(
                                    fieldWithPath("data.state").description("세션 상태").docsField(
                                        JsonFieldType.STRING,
                                        example = state.value,
                                        enumValues = AuthSessionState.entries.map { it.value },
                                    ),
                                    fieldWithPath("data.user").description("authenticated일 때만 현재 사용자").docsField(
                                        JsonFieldType.OBJECT,
                                        optional = true,
                                    ),
                                    fieldWithPath("data.user.userId").description("사용자 ID").docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        contractRequired = true,
                                        example = DocsFixtures.MEMBER_ID,
                                    ),
                                    fieldWithPath("data.user.name").description("이름").docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        contractRequired = true,
                                        example = "문서 사용자",
                                    ),
                                    fieldWithPath("data.user.email").description("이메일").docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        contractRequired = true,
                                        example = "user@example.com",
                                    ),
                                    fieldWithPath("data.user.image").description("프로필 이미지").docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                    ),
                                    fieldWithPath("data.user.language")
                                        .description("계정 화면 언어. 고르지 않았으면 null")
                                        .docsField(
                                            JsonFieldType.STRING,
                                            optional = true,
                                            nullable = true,
                                            contractRequired = true,
                                            example = "en",
                                            enumValues = listOf("ko", "en"),
                                        ),
                                ).toTypedArray(),
                            ),
                        ),
                    ),
                )
        }
    }

    @Autowired
    private lateinit var refreshTokensService: RefreshTokensService

    @Autowired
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
            refreshTokenMaxAge = Duration.ofDays(30),
        )

        mockMvc.perform(
            post("/v1/auth/refresh")
                .cookie(Cookie("refresh_token", DocsFixtures.REFRESH_TOKEN))
                .header(HttpHeaders.COOKIE, "refresh_token=${DocsFixtures.REFRESH_TOKEN}")
                .header(HttpHeaders.USER_AGENT, "Heymoa Docs Client")
                // 클라이언트 IP 는 헤더가 아니라 컨테이너가 복원한 remoteAddr 다 (`clientIpOf`)
                .with { request -> request.apply { remoteAddr = "203.0.113.10" } }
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
