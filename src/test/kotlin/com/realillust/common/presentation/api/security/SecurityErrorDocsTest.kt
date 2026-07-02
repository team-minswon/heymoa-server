package com.realillust.common.presentation.api.security

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.support.dsl.appErrorFields
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.restdocs.RestDocumentationContextProvider
import org.springframework.restdocs.RestDocumentationExtension
import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.documentationConfiguration
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.InsufficientAuthenticationException
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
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
    fun `잘못된 access token 응답을 문서화한다`() {
        mockMvc.perform(get("/v1/users/me").cookie(jakarta.servlet.http.Cookie("access_token", "invalid.jwt.token")))
            .andExpect(status().isUnauthorized)
            .andDo(
                document(
                    "security-invalid-access-token",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("잘못된 access token")
                        .description("access token이 유효하지 않으면 공통 에러 응답을 반환합니다.")
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.INVALID_ACCESS_TOKEN)),
                ),
            )
    }

    @Test
    fun `만료된 access token 응답을 문서화한다`() {
        mockMvc.perform(get("/v1/users/me").cookie(jakarta.servlet.http.Cookie("access_token", "expired.jwt.token")))
            .andExpect(status().isUnauthorized)
            .andDo(
                document(
                    "security-expired-access-token",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("만료된 access token")
                        .description("access token이 만료되면 공통 에러 응답을 반환합니다.")
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.ACCESS_TOKEN_EXPIRED)),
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

    @Test
    fun `Google OAuth authorization 시작 redirect를 문서화한다`() {
        mockMvc.perform(get("/v1/auth/oauth2/authorize/google"))
            .andExpect(status().isFound)
            .andExpect(
                header().string(HttpHeaders.LOCATION, org.hamcrest.Matchers.startsWith("https://accounts.google.com/")),
            )
            .andDo(
                document(
                    "security-google-oauth-authorize",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("Google OAuth 인증 시작")
                        .description("Google OAuth 인증을 시작하고 authorization request cookie를 설정한 뒤 Google로 redirect합니다.")
                        .responseHeaders(
                            headerWithName(HttpHeaders.LOCATION).description("Google OAuth authorization URL"),
                            headerWithName(HttpHeaders.SET_COOKIE).description("OAuth authorization request cookie"),
                        )
                        .responseSchema(Schema("OAuth2AuthorizationRedirect")),
                ),
            )
    }

    @Test
    fun `Google OAuth callback 성공 redirect를 문서화한다`() {
        mockMvc.perform(
            get("/v1/auth/oauth2/callback/google")
                .param("code", "mock_auth_code")
                .param("state", "mock_state_value"),
        )
            .andExpect(status().isFound)
            .andExpect(
                header().string(
                    HttpHeaders.LOCATION,
                    org.hamcrest.Matchers.containsString("/auth/callback"),
                ),
            )
            .andDo(
                document(
                    "security-google-oauth-callback-success",
                    ResourceSnippetParameters.builder()
                        .tag("Security")
                        .summary("Google OAuth 인증 성공 콜백")
                        .description("OAuth 인증에 성공하면 access_token 및 refresh_token 쿠키를 설정하고 지정된 URL로 리다이렉트합니다.")
                        .queryParameters(
                            parameterWithName("code").description("OAuth authorization code"),
                            parameterWithName("state").description("CSRF 방지용 state 값"),
                        )
                        .responseHeaders(
                            headerWithName(HttpHeaders.LOCATION).description("로그인 완료 후 리다이렉트할 프론트엔드 Callback URL"),
                            headerWithName(HttpHeaders.SET_COOKIE).description("설정되는 access_token / refresh_token 쿠키들"),
                        )
                        .responseSchema(Schema("OAuth2CallbackSuccessRedirect")),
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

        @GetMapping("/v1/auth/oauth2/authorize/google")
        fun authorizeGoogle(): Unit = Unit

        @GetMapping("/v1/auth/oauth2/callback/google")
        fun oauth2Callback(): Unit = Unit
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

                "/v1/users/me" -> handleUserMe(request, response)

                "/v1/organizations/org_other" -> accessDeniedHandler.handle(
                    request,
                    response,
                    AccessDeniedException("권한이 없습니다."),
                )

                "/v1/auth/oauth2/authorize/google" -> {
                    response.status = HttpStatus.FOUND.value()
                    response.addHeader(HttpHeaders.LOCATION, "https://accounts.google.com/o/oauth2/v2/auth")
                    response.addHeader(
                        HttpHeaders.SET_COOKIE,
                        "oauth2_auth_request=encoded; Path=/; HttpOnly; SameSite=Lax",
                    )
                    response.addHeader(
                        HttpHeaders.SET_COOKIE,
                        "oauth2_return_to=/console; Path=/; HttpOnly; SameSite=Lax",
                    )
                }

                "/v1/auth/oauth2/callback/google" -> {
                    response.status = HttpStatus.FOUND.value()
                    response.addHeader(HttpHeaders.LOCATION, "https://console.realillust.com/auth/callback?returnTo=/editor")
                    response.addHeader(
                        HttpHeaders.SET_COOKIE,
                        "access_token=mock_jwt_token; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=3600",
                    )
                    response.addHeader(
                        HttpHeaders.SET_COOKIE,
                        "refresh_token=mock_refresh_token; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=604800",
                    )
                }

                else -> filterChain.doFilter(request, response)
            }
        }

        private fun handleUserMe(request: HttpServletRequest, response: HttpServletResponse) {
            val accessToken = request.cookies?.firstOrNull { it.name == "access_token" }?.value
            when (accessToken) {
                "invalid.jwt.token" -> authenticationEntryPoint.commence(
                    request,
                    response,
                    InvalidAccessTokenAuthenticationException(RuntimeException("JWT 검증 실패")),
                )

                "expired.jwt.token" -> authenticationEntryPoint.commence(
                    request,
                    response,
                    AccessTokenExpiredAuthenticationException(RuntimeException("JWT 만료")),
                )

                else -> authenticationEntryPoint.commence(
                    request,
                    response,
                    InsufficientAuthenticationException("인증이 필요합니다."),
                )
            }
        }
    }
}
