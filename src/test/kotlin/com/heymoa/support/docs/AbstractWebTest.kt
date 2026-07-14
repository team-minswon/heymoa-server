package com.heymoa.support.docs

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.common.presentation.api.security.AppResponseWriter
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.common.presentation.api.security.CookieBearerTokenResolver
import com.heymoa.common.presentation.api.security.RestAccessDeniedHandler
import com.heymoa.common.presentation.api.security.RestAuthenticationEntryPoint
import com.heymoa.common.presentation.api.security.SecurityConfig
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationFailureHandler
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandler
import com.ninjasquad.springmockk.MockkBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Import
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.web.context.WebApplicationContext

@ActiveProfiles("test")
@EnableConfigurationProperties(AuthProperties::class)
@Import(
    SecurityConfig::class,
    GlobalExceptionHandler::class,
    AppResponseWriter::class,
    RestAuthenticationEntryPoint::class,
    RestAccessDeniedHandler::class,
    CookieBearerTokenResolver::class,
)
abstract class AbstractWebTest {
    @Autowired
    protected lateinit var context: WebApplicationContext

    @Autowired
    protected lateinit var objectMapper: ObjectMapper

    protected lateinit var mockMvc: MockMvc

    @MockkBean
    private lateinit var oauth2AuthenticationSuccessHandler: OAuth2AuthenticationSuccessHandler

    @MockkBean
    private lateinit var oauth2AuthenticationFailureHandler: OAuth2AuthenticationFailureHandler

    @MockkBean
    private lateinit var cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository

    @MockkBean
    private lateinit var clientRegistrationRepository: ClientRegistrationRepository

    @MockkBean
    private lateinit var jwtDecoder: JwtDecoder
}
