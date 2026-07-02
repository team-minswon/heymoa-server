package com.realillust.docs.security

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.security.RestAccessDeniedHandler
import com.realillust.common.presentation.api.security.RestAuthenticationEntryPoint
import com.realillust.common.presentation.api.security.SecurityErrorResponseWriter
import com.realillust.docs.support.dsl.appErrorFields
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.http.HttpHeaders
import org.springframework.restdocs.RestDocumentationContextProvider
import org.springframework.restdocs.RestDocumentationExtension
import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.documentationConfiguration
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.InsufficientAuthenticationException
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.filter.OncePerRequestFilter

@ExtendWith(RestDocumentationExtension::class)
class SecurityErrorDocsTest {
    private lateinit var mockMvc: MockMvc

    @BeforeEach
    fun setUp(restDocumentation: RestDocumentationContextProvider) {
        val objectMapper = jacksonObjectMapper().findAndRegisterModules()
        val writer = SecurityErrorResponseWriter(objectMapper)
        val authenticationEntryPoint = RestAuthenticationEntryPoint(writer)
        val accessDeniedHandler = RestAccessDeniedHandler(writer)

        val builder: StandaloneMockMvcBuilder = MockMvcBuilders.standaloneSetup(SecurityExampleController())
        builder.addFilters<StandaloneMockMvcBuilder>(
            SecurityExampleFilter(writer, authenticationEntryPoint, accessDeniedHandler),
        )
        mockMvc = builder
            .apply<StandaloneMockMvcBuilder>(
                documentationConfiguration(restDocumentation)
                    .operationPreprocessors()
                    .withRequestDefaults(prettyPrint())
                    .withResponseDefaults(prettyPrint()),
            )
            .build()
    }

    @Test
    fun `API key 인증 실패 응답을 문서화한다`() {
        mockMvc.perform(
            post("/v1/analyses")
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid_api_key"),
        )
            .andExpect(status().isUnauthorized)
            .andDo(
                document(
                    "security-api-key-authentication-failed",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("API key 인증 실패")
                        .description("개발자 API에서 API key 인증에 실패하면 공통 에러 응답을 반환합니다.")
                        .requestHeaders(headerWithName(HttpHeaders.AUTHORIZATION).description("API key bearer 인증 헤더"))
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.API_KEY_AUTHENTICATION_FAILED)),
                ),
            )
    }

    @Test
    fun `사용자 인증 누락 응답을 문서화한다`() {
        mockMvc.perform(get("/v1/users/me"))
            .andExpect(status().isUnauthorized)
            .andDo(
                document(
                    "security-user-authentication-required",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("사용자 인증 필요")
                        .description("사용자 API에서 인증 정보가 없으면 공통 에러 응답을 반환합니다.")
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.UNAUTHORIZED)),
                ),
            )
    }

    @Test
    fun `사용자 API 권한 없음 응답을 문서화한다`() {
        mockMvc.perform(get("/v1/organizations/org_other"))
            .andExpect(status().isForbidden)
            .andDo(
                document(
                    "security-user-access-denied",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("사용자 API 권한 없음")
                        .description("사용자 API에서 인증은 되었지만 접근 권한이 없으면 공통 에러 응답을 반환합니다.")
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.FORBIDDEN)),
                ),
            )
    }

    @RestController
    private class SecurityExampleController {
        @PostMapping("/v1/analyses")
        fun createAnalysis(): Unit = Unit

        @GetMapping("/v1/users/me")
        fun getCurrentUser(): Unit = Unit

        @GetMapping("/v1/organizations/org_other")
        fun getOrganization(): Unit = Unit
    }

    private class SecurityExampleFilter(
        private val securityErrorResponseWriter: SecurityErrorResponseWriter,
        private val authenticationEntryPoint: RestAuthenticationEntryPoint,
        private val accessDeniedHandler: RestAccessDeniedHandler,
    ) : OncePerRequestFilter() {
        override fun doFilterInternal(
            request: HttpServletRequest,
            response: HttpServletResponse,
            filterChain: FilterChain,
        ) {
            when (request.requestURI) {
                "/v1/analyses" -> securityErrorResponseWriter.write(
                    response,
                    AppErrorType.API_KEY_AUTHENTICATION_FAILED,
                )

                "/v1/users/me" -> authenticationEntryPoint.commence(
                    request,
                    response,
                    InsufficientAuthenticationException("인증이 필요합니다."),
                )

                "/v1/organizations/org_other" -> accessDeniedHandler.handle(
                    request,
                    response,
                    AccessDeniedException("권한이 없습니다."),
                )

                else -> filterChain.doFilter(request, response)
            }
        }
    }
}
