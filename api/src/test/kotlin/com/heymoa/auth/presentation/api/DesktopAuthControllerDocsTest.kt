package com.heymoa.auth.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.application.exception.DesktopLoginAdmissionUnavailableException
import com.heymoa.auth.application.exception.DesktopLoginRateLimitedException
import com.heymoa.auth.infra.DesktopLoginAdmission
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.shared.domain.Language
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.docsField
import io.mockk.every
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class DesktopAuthControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var handler: DesktopAuthHandler

    @Autowired private lateinit var admission: DesktopLoginAdmission
    private val state = "s".repeat(43)
    private val secret = "v".repeat(43)
    private val startDescription = "PKCE challenge와 앱 state에 결합한 브라우저 로그인 URL을 발급한다. 임의 redirect는 받지 않는다."
    private val exchangeDescription = "state·PKCE 검증 후 일회용 code를 소비하고 Electron session에 HttpOnly 쿠키를 설정한다."
    private fun startResource() = resourceDetails().tag(
        "Auth",
    ).summary("데스크톱 로그인 시작").description(startDescription).requestSchema(Schema("DesktopLoginStartRequest"))
    private fun exchangeResource() = resourceDetails().tag(
        "Auth",
    ).summary("데스크톱 로그인 교환").description(exchangeDescription).requestSchema(Schema("DesktopLoginExchangeRequest"))
    private fun startBody() = """{"state":"$state","codeChallenge":"$secret"}"""
    private fun exchangeBody() = """{"code":"$secret","state":"$state","codeVerifier":"$secret"}"""
    private fun startFields() = requestFields(
        fieldWithPath(
            "state",
        ).description("앱이 생성한 랜덤 state").docsField(JsonFieldType.STRING, minLength = 32, maxLength = 128),
        fieldWithPath(
            "codeChallenge",
        ).description("S256 PKCE challenge").docsField(JsonFieldType.STRING, minLength = 43, maxLength = 43),
        fieldWithPath("language")
            .description("앱 화면 언어. 브라우저 인증 완료 화면을 이 언어로 그린다. 없으면 한국어(구버전 앱)")
            .docsField(JsonFieldType.STRING, optional = true, example = "en", enumValues = listOf("ko", "en")),
    )
    private fun exchangeFields() = requestFields(
        fieldWithPath(
            "code",
        ).description("브라우저 callback의 일회용 교환 code").docsField(JsonFieldType.STRING, minLength = 43, maxLength = 43),
        fieldWithPath(
            "state",
        ).description("시작 요청과 같은 앱 state").docsField(JsonFieldType.STRING, minLength = 32, maxLength = 128),
        fieldWithPath(
            "codeVerifier",
        ).description("앱 main에 보관한 PKCE verifier").docsField(JsonFieldType.STRING, minLength = 43, maxLength = 128),
    )

    @Test
    fun `로그인을 시작하면 시스템 브라우저 URL을 반환한다`() {
        every { handler.start(state, secret, language = Language.EN) } returns secret
        val body = """{"state":"$state","codeChallenge":"$secret","language":"en"}"""
        mockMvc.perform(post("/v1/auth/desktop/start").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk).andExpect(
                jsonPath("$.data.authorizeUrl").value(
                    "http://localhost:8080/v1/auth/desktop/authorize?ticket=$secret",
                ),
            )
            .andDo(
                document(
                    "startDesktopLogin_Success",
                    startResource().responseSchema(Schema("DesktopAuthorizeResponse")),
                    snippets = arrayOf(
                        startFields(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.authorizeUrl",
                                ).description("시스템 브라우저에서 열 URL").docsField(JsonFieldType.STRING),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { handler.start(state, secret, language = Language.EN) }
    }

    @Test
    fun `언어 없이 보내는 구버전 앱 요청도 시작한다`() {
        every { handler.start(state, secret) } returns secret
        mockMvc.perform(post("/v1/auth/desktop/start").contentType(MediaType.APPLICATION_JSON).content(startBody()))
            .andExpect(status().isOk)
        verify(exactly = 1) { handler.start(state, secret, language = null) }
    }

    @Test
    fun `지원하지 않는 언어는 시작하지 않는다`() {
        val body = """{"state":"$state","codeChallenge":"$secret","language":"ja"}"""
        mockMvc.perform(post("/v1/auth/desktop/start").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
        verify(exactly = 0) { handler.start(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `임의 redirect를 state로 보내면 시작하지 않는다`() {
        val invalidBody = """{"state":"https://evil.test","codeChallenge":"$secret"}"""
        mockMvc.perform(post("/v1/auth/desktop/start").contentType(MediaType.APPLICATION_JSON).content(invalidBody))
            .andExpect(status().isBadRequest)
            .andDo(
                document(
                    "startDesktopLogin_BadRequest",
                    startResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        startFields(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 0) { handler.start(any(), any()) }
    }

    @Test
    fun `교환 성공은 body 대신 HttpOnly 쿠키로 세션을 반환한다`() {
        every { handler.exchange(secret, state, secret, any(), any()) } returns
            OAuth2LoginResult("access-secret", "refresh-secret", "user-id")
        mockMvc.perform(
            post("/v1/auth/desktop/exchange").contentType(MediaType.APPLICATION_JSON).content(exchangeBody()),
        )
            .andExpect(status().isOk).andExpect(jsonPath("$.data.message").value("데스크톱 로그인이 완료되었습니다."))
            .andExpect { result ->
                assertThat(result.response.contentAsString).doesNotContain("access-secret", "refresh-secret")
                val cookies = result.response.getHeaders(HttpHeaders.SET_COOKIE)
                assertThat(cookies.map { it.substringBefore("=") })
                    .containsExactlyInAnyOrder("access_token", "refresh_token")
                assertThat(cookies).allMatch { it.contains("HttpOnly") }
            }
            .andDo(
                document(
                    "exchangeDesktopLogin_Success",
                    exchangeResource().responseSchema(Schema("RefreshTokensResponse")),
                    snippets = arrayOf(
                        exchangeFields(),
                        responseHeaders(
                            headerWithName(
                                HttpHeaders.SET_COOKIE,
                            ).description("access_token·refresh_token HttpOnly 쿠키"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.message").description("처리 결과 메시지").docsField(JsonFieldType.STRING),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { handler.exchange(secret, state, secret, any(), any()) }
    }

    @Test
    fun `만료 또는 재사용한 code는 쿠키 없이 거부한다`() {
        every { handler.exchange(secret, state, secret, any(), any()) } throws InvalidDesktopAuthException()
        mockMvc.perform(
            post("/v1/auth/desktop/exchange").contentType(MediaType.APPLICATION_JSON).content(exchangeBody()),
        )
            .andExpect(status().isBadRequest).andExpect {
                assertThat(it.response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty()
            }
            .andDo(
                document(
                    "exchangeDesktopLogin_InvalidDesktopAuthException",
                    exchangeResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        exchangeFields(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `영어 앱의 인증 진입은 흐름에 저장된 언어를 인가 왕복으로 전달한다`() {
        every { handler.launch(secret) } returns Language.EN
        mockMvc.perform(get("/v1/auth/desktop/authorize").queryParam("ticket", secret))
            .andExpect(status().isFound)
            .andExpect { result ->
                assertThat(result.response.getHeader(HttpHeaders.LOCATION))
                    .isEqualTo(
                        "http://localhost:8080/v1/auth/oauth2/authorize/google?desktopTicket=$secret&language=en",
                    )
            }
    }

    @Test
    fun `시작 ticket은 등록된 Google 경로로만 이동한다`() {
        every { handler.launch(secret) } returns null
        mockMvc.perform(get("/v1/auth/desktop/authorize").queryParam("ticket", secret))
            .andExpect(status().isFound)
            .andExpect { result ->
                assertThat(result.response.getHeader(HttpHeaders.LOCATION))
                    .isEqualTo("http://localhost:8080/v1/auth/oauth2/authorize/google?desktopTicket=$secret")
            }
            .andDo(
                document(
                    "authorizeDesktopLogin_Success",
                    resourceDetails().tag(
                        "Auth",
                    ).summary("데스크톱 브라우저 인증 진입").description("시작 ticket을 한 번만 소비하고 기존 등록 Google 인증으로 이동한다."),
                    snippets = arrayOf(
                        queryParameters(parameterWithName("ticket").description("일회용 시작 ticket")),
                        responseHeaders(headerWithName(HttpHeaders.LOCATION).description("기존 서버 Google authorize URL")),
                    ),
                ),
            )
        verify(exactly = 1) { handler.launch(secret) }
    }

    @Test
    fun `로그인 유입 초과는 재시도 시간과 429를 반환한다`() {
        every { admission.admit(any()) } throws DesktopLoginRateLimitedException(30)
        mockMvc.perform(post("/v1/auth/desktop/start").contentType(MediaType.APPLICATION_JSON).content(startBody()))
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.error.code").value("DESKTOP_LOGIN_RATE_LIMITED"))
            .andExpect { assertThat(it.response.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("30") }
            .andDo(
                document(
                    "startDesktopLogin_DesktopLoginRateLimitedException",
                    startResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        startFields(),
                        responseHeaders(headerWithName(HttpHeaders.RETRY_AFTER).description("다시 시도하기 전 기다릴 초")),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 0) { handler.start(any(), any()) }
    }

    @Test
    fun `로그인 제한 저장소 장애는 503으로 저장 전에 거부한다`() {
        every { admission.admit(any()) } throws
            DesktopLoginAdmissionUnavailableException(IllegalStateException("offline"))
        mockMvc.perform(post("/v1/auth/desktop/start").contentType(MediaType.APPLICATION_JSON).content(startBody()))
            .andExpect(status().isServiceUnavailable)
            .andDo(
                document(
                    "startDesktopLogin_DesktopLoginAdmissionUnavailableException",
                    startResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        startFields(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 0) { handler.start(any(), any()) }
    }
}
