package com.heymoa.auth.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.ConfirmSignupService
import com.heymoa.auth.application.GetSignupContextService
import com.heymoa.auth.application.dto.ConfirmSignupCommand
import com.heymoa.auth.application.dto.ConfirmSignupResult
import com.heymoa.auth.application.dto.SignupContextResult
import com.heymoa.auth.application.exception.ConsumedSignupTicketException
import com.heymoa.auth.application.exception.ExpiredSignupTicketException
import com.heymoa.auth.application.exception.SignupConflictException
import com.heymoa.auth.application.exception.SignupTicketRequiredException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(AuthSignupController::class)
@Import(AuthCookieWriter::class, SignupOriginValidator::class)
class AuthSignupControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getSignupContextService: GetSignupContextService

    @MockkBean
    private lateinit var confirmSignupService: ConfirmSignupService

    @Test
    fun `가입 확인 정보를 조회한다`() {
        every { getSignupContextService("signup-ticket-example") } returns SignupContextResult(
            email = "invitee@example.com",
            name = "홍길동",
            image = "https://example.com/profile.png",
            expiresAt = Instant.parse("2026-07-18T00:10:00Z"),
            invitationId = DocsFixtures.WORKSPACE_ID,
        )

        mockMvc.perform(
            get("/v1/auth/signup/context")
                .cookie(Cookie("signup_ticket", "signup-ticket-example"))
                .header(HttpHeaders.COOKIE, "signup_ticket=signup-ticket-example")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.email").value("invitee@example.com"))
            .andExpect(jsonPath("$.data.invitationId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "getSignupContext_Success",
                    resourceDetails = resourceDetails()
                        .tag("Auth Signup")
                        .summary("가입 확인 정보 조회")
                        .description("HttpOnly 가입 티켓 쿠키로 Google 가입 정보와 연결된 초대 문맥을 조회한다.")
                        .responseSchema(Schema("SignupContextResponse")),
                    snippets = arrayOf(
                        requestHeaders(
                            headerWithName(HttpHeaders.COOKIE).description("signup_ticket HttpOnly 쿠키").optional(),
                        ),
                        responseHeaders(
                            headerWithName(HttpHeaders.CACHE_CONTROL).description("민감한 가입 정보 캐시 방지"),
                        ),
                        responseFields(*signupContextResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { getSignupContextService("signup-ticket-example") }
    }

    @Test
    fun `가입 티켓 쿠키가 없으면 인증 필요를 응답한다`() {
        every { getSignupContextService(null) } throws SignupTicketRequiredException()

        mockMvc.perform(get("/v1/auth/signup/context").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("SIGNUP_TICKET_REQUIRED"))
            .andDo(
                documentSignupContextError(
                    identifier = "getSignupContext_SignupTicketRequiredException",
                    description = "가입 티켓 쿠키가 없으면 401을 응답하고 잘못된 쿠키를 만료한다.",
                    includeCookieHeader = false,
                ),
            )
    }

    @Test
    fun `가입 티켓이 만료되면 만료 응답을 반환한다`() {
        every { getSignupContextService("expired-ticket") } throws ExpiredSignupTicketException()

        mockMvc.perform(
            get("/v1/auth/signup/context")
                .cookie(Cookie("signup_ticket", "expired-ticket"))
                .header(HttpHeaders.COOKIE, "signup_ticket=expired-ticket")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isGone)
            .andExpect(jsonPath("$.error.code").value("SIGNUP_TICKET_EXPIRED"))
            .andDo(
                documentSignupContextError(
                    identifier = "getSignupContext_ExpiredSignupTicketException",
                    description = "가입 티켓이 만료되면 410을 응답하고 쿠키를 만료한다.",
                    includeCookieHeader = true,
                ),
            )
    }

    @Test
    fun `가입을 명시적으로 확정한다`() {
        every {
            confirmSignupService(
                ConfirmSignupCommand(
                    rawSignupTicket = "signup-ticket-example",
                    name = "홍길동",
                    ipAddress = "203.0.113.10",
                    userAgent = "Heymoa Docs Client",
                ),
            )
        } returns ConfirmSignupResult(
            userId = DocsFixtures.MEMBER_ID,
            defaultWorkspaceId = DocsFixtures.WORKSPACE_ID,
            invitationId = DocsFixtures.PROJECT_ID,
            accessToken = DocsFixtures.ACCESS_TOKEN,
            refreshToken = DocsFixtures.REFRESH_TOKEN,
        )

        mockMvc.perform(
            post("/v1/auth/signup/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.USER_AGENT, "Heymoa Docs Client")
                .header("X-Forwarded-For", "203.0.113.10, 10.0.0.1")
                .cookie(Cookie("signup_ticket", "signup-ticket-example"))
                .header(HttpHeaders.COOKIE, "signup_ticket=signup-ticket-example")
                .content(objectMapper.writeValueAsString(mapOf("name" to "홍길동"))),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.userId").value(DocsFixtures.MEMBER_ID))
            .andExpect(jsonPath("$.data.defaultWorkspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andExpect(jsonPath("$.data.invitationId").value(DocsFixtures.PROJECT_ID))
            .andDo(
                document(
                    identifier = "confirmSignup_Success",
                    resourceDetails = resourceDetails()
                        .tag("Auth Signup")
                        .summary("가입 확정")
                        .description("이름을 명시적으로 확정하고 계정과 기본 워크스페이스를 만든 뒤 인증 쿠키를 발급한다.")
                        .requestSchema(Schema("ConfirmSignupRequest"))
                        .responseSchema(Schema("ConfirmSignupResponse")),
                    snippets = arrayOf(
                        signupConfirmRequestHeaders(),
                        requestFields(confirmSignupNameField()),
                        responseHeaders(
                            headerWithName(HttpHeaders.SET_COOKIE)
                                .description("access_token, refresh_token 발급 및 signup_ticket 만료"),
                            headerWithName(HttpHeaders.CACHE_CONTROL).description("가입 결과 캐시 방지"),
                        ),
                        responseFields(*confirmSignupResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `가입 이름이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post("/v1/auth/signup/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .cookie(Cookie("signup_ticket", "signup-ticket-example"))
                .header(HttpHeaders.COOKIE, "signup_ticket=signup-ticket-example")
                .content(objectMapper.writeValueAsString(mapOf("name" to "   "))),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                documentConfirmError(
                    identifier = "confirmSignup_BadRequest",
                    description = "이름이 공백이거나 100자를 초과하면 400을 응답하고 가입 티켓은 유지한다.",
                    includeOrigin = true,
                    includeRequestFields = true,
                ),
            )

        verify(exactly = 0) { confirmSignupService(any()) }
    }

    @Test
    fun `가입 Origin이 없으면 권한 없음 응답을 반환한다`() {
        mockMvc.perform(
            post("/v1/auth/signup/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .cookie(Cookie("signup_ticket", "signup-ticket-example"))
                .header(HttpHeaders.COOKIE, "signup_ticket=signup-ticket-example")
                .content(objectMapper.writeValueAsString(mapOf("name" to "홍길동"))),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"))
            .andDo(
                documentConfirmError(
                    identifier = "confirmSignup_InvalidSignupOriginException",
                    description = "정확한 프론트엔드 Origin이 없으면 403을 응답한다.",
                    includeOrigin = false,
                    includeRequestFields = true,
                ),
            )

        verify(exactly = 0) { confirmSignupService(any()) }
    }

    @Test
    fun `이미 소비된 가입 티켓이면 충돌 응답을 반환한다`() {
        every { confirmSignupService(any()) } throws ConsumedSignupTicketException()

        performValidConfirm()
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("SIGNUP_TICKET_ALREADY_CONSUMED"))
            .andDo(
                documentConfirmError(
                    identifier = "confirmSignup_ConsumedSignupTicketException",
                    description = "이미 가입에 사용된 티켓이면 409를 응답하고 티켓 쿠키를 만료한다.",
                    includeOrigin = true,
                    includeRequestFields = true,
                    includeExpiredCookie = true,
                ),
            )
    }

    @Test
    fun `가입 티켓이 없으면 인증 필요 응답을 반환한다`() {
        every { confirmSignupService(any()) } throws SignupTicketRequiredException()

        mockMvc.perform(
            post("/v1/auth/signup/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .content(objectMapper.writeValueAsString(mapOf("name" to "홍길동"))),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("SIGNUP_TICKET_REQUIRED"))
            .andDo(
                documentConfirmError(
                    identifier = "confirmSignup_SignupTicketRequiredException",
                    description = "가입 티켓 쿠키가 없으면 401을 응답하고 잘못된 티켓 쿠키를 만료한다.",
                    includeOrigin = true,
                    includeRequestFields = true,
                    includeExpiredCookie = true,
                ),
            )
    }

    @Test
    fun `가입 데이터가 먼저 생성됐으면 충돌 응답을 반환한다`() {
        every { confirmSignupService(any()) } throws SignupConflictException()

        performValidConfirm()
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("SIGNUP_CONFLICT"))
            .andDo(
                documentConfirmError(
                    identifier = "confirmSignup_SignupConflictException",
                    description = "동시 요청으로 계정이나 이메일이 먼저 생성됐으면 409를 응답하고 티켓은 유지한다.",
                    includeOrigin = true,
                    includeRequestFields = true,
                ),
            )
    }

    private fun performValidConfirm() = mockMvc.perform(
        post("/v1/auth/signup/confirm")
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.ORIGIN, "http://localhost:3000")
            .cookie(Cookie("signup_ticket", "signup-ticket-example"))
            .header(HttpHeaders.COOKIE, "signup_ticket=signup-ticket-example")
            .content(objectMapper.writeValueAsString(mapOf("name" to "홍길동"))),
    )

    private fun documentSignupContextError(identifier: String, description: String, includeCookieHeader: Boolean) =
        document(
            identifier = identifier,
            resourceDetails = resourceDetails()
                .tag("Auth Signup")
                .summary("가입 확인 정보 조회")
                .description(description)
                .responseSchema(Schema("AppErrorResponse")),
            snippets = buildList {
                if (includeCookieHeader) {
                    add(
                        requestHeaders(
                            headerWithName(HttpHeaders.COOKIE).description("signup_ticket HttpOnly 쿠키").optional(),
                        ),
                    )
                }
                add(
                    responseHeaders(
                        headerWithName(HttpHeaders.SET_COOKIE).description("만료된 signup_ticket 쿠키"),
                    ),
                )
                add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
            }.toTypedArray(),
        )

    private fun documentConfirmError(
        identifier: String,
        description: String,
        includeOrigin: Boolean,
        includeRequestFields: Boolean,
        includeExpiredCookie: Boolean = false,
    ) = document(
        identifier = identifier,
        resourceDetails = resourceDetails()
            .tag("Auth Signup")
            .summary("가입 확정")
            .description(description)
            .requestSchema(Schema("ConfirmSignupRequest"))
            .responseSchema(Schema("AppErrorResponse")),
        snippets = buildList {
            add(
                requestHeaders(
                    *buildList {
                        add(headerWithName(HttpHeaders.COOKIE).description("signup_ticket HttpOnly 쿠키").optional())
                        if (includeOrigin) {
                            add(headerWithName(HttpHeaders.ORIGIN).description("허용된 프론트엔드 Origin"))
                        }
                    }.toTypedArray(),
                ),
            )
            if (includeRequestFields) add(requestFields(confirmSignupNameField()))
            if (includeExpiredCookie) {
                add(responseHeaders(headerWithName(HttpHeaders.SET_COOKIE).description("만료된 signup_ticket 쿠키")))
            }
            add(
                responseFields(
                    *(
                        if (identifier.endsWith("BadRequest")) {
                            AppResponseDocumentation.validationErrorResponseFields()
                        } else {
                            AppResponseDocumentation.errorResponseFields()
                        }
                        ).toTypedArray(),
                ),
            )
        }.toTypedArray(),
    )

    private fun signupConfirmRequestHeaders() = requestHeaders(
        headerWithName(HttpHeaders.COOKIE).description("signup_ticket HttpOnly 쿠키").optional(),
        headerWithName(HttpHeaders.ORIGIN).description("허용된 프론트엔드 Origin"),
        headerWithName(HttpHeaders.USER_AGENT).description("클라이언트 User-Agent").optional(),
        headerWithName("X-Forwarded-For").description("프록시가 전달한 클라이언트 IP 목록").optional(),
    )

    private fun confirmSignupNameField() = fieldWithPath("name")
        .description("가입할 사용자 이름")
        .docsField(
            type = JsonFieldType.STRING,
            example = "홍길동",
            minLength = 1,
            maxLength = 100,
        )

    private fun signupContextResponseFields() = AppResponseDocumentation.successResponseFields(
        fieldWithPath("data.email").description("Google에서 확인된 수정 불가 이메일")
            .docsField(JsonFieldType.STRING, example = "invitee@example.com", format = "email"),
        fieldWithPath("data.name").description("가입 확인 화면의 초기 이름")
            .docsField(JsonFieldType.STRING, example = "홍길동", minLength = 1, maxLength = 100),
        fieldWithPath("data.image").description("Google 프로필 이미지 URL")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = "https://example.com/profile.png",
                format = "uri",
            ),
        instantField("data.expiresAt", "가입 티켓 만료 시각"),
        fieldWithPath("data.invitationId").description("연결된 초대 TSID")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = DocsFixtures.WORKSPACE_ID,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
            ),
    )

    private fun confirmSignupResponseFields() = AppResponseDocumentation.successResponseFields(
        tsidField("data.userId", "생성된 사용자 TSID", DocsFixtures.MEMBER_ID),
        tsidField("data.defaultWorkspaceId", "생성된 개인 기본 워크스페이스 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("data.invitationId").description("가입 후 돌아갈 초대 TSID")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = DocsFixtures.PROJECT_ID,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
            ),
    )
}
