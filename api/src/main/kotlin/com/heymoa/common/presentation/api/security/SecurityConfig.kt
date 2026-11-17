package com.heymoa.common.presentation.api.security

import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.auth.presentation.api.security.RealtimeTicketAuthenticationFilter
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationFailureHandler
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandler
import com.heymoa.shared.infra.AuthProperties
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.security.web.savedrequest.NullRequestCache
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val authProperties: AuthProperties,
    private val authenticationEntryPoint: RestAuthenticationEntryPoint,
    private val accessDeniedHandler: RestAccessDeniedHandler,
    private val oauth2AuthenticationSuccessHandler: OAuth2AuthenticationSuccessHandler,
    private val oauth2AuthenticationFailureHandler: OAuth2AuthenticationFailureHandler,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val cookieBearerTokenResolver: CookieBearerTokenResolver,
    private val realtimeTicketPort: RealtimeTicketPort,
    @Value("\${internal-api.token}") private val internalApiToken: String,
) {

    @Bean
    @Order(0)
    @Profile("!dev")
    fun actuatorSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
        permitAllChain(http, EndpointRequest.to("health"))

    /**
     * `toAnyEndpoint()` 를 쓰지 않습니다. yml 의 노출 목록 한 줄로 `heapdump` 가 인증 없이 열릴 수 있어 여는 이름을 여기 적습니다.
     * 관리 포트를 갈라도 `ServletManagementChildContextConfiguration` 이 이 체인을 자식 컨텍스트에 다시 걸어, 이 빈 없이는 8081 의 `/actuator/env` 도
     * 401 입니다.
     */
    @Bean
    @Order(0)
    @Profile("dev")
    fun devActuatorSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
        permitAllChain(http, EndpointRequest.to("health", "info", "env", "configprops"))

    private fun permitAllChain(http: HttpSecurity, endpoints: RequestMatcher): SecurityFilterChain {
        http {
            securityMatcher(endpoints)
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { NullRequestCache() }
            csrf { disable() }
            authorizeHttpRequests {
                authorize(anyRequest, permitAll)
            }
        }
        return http.build()
    }

    @Bean
    @Order(1)
    fun internalSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            securityMatcher("/internal/**")
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { NullRequestCache() }
            csrf { disable() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            exceptionHandling {
                authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
                accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
            }
            addFilterBefore<UsernamePasswordAuthenticationFilter>(InternalTokenAuthenticationFilter(internalApiToken))
            authorizeHttpRequests {
                authorize(anyRequest, authenticated)
            }
        }
        return http.build()
    }

    // 경로를 가리지 않는 이 체인이 맨 끝이어야 합니다
    @Bean
    @Order(4)
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { NullRequestCache() }
            csrf { disable() }
            cors { corsConfigurationSource() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            oauth2Login {
                authorizationEndpoint {
                    baseUri = "/v1/auth/oauth2/authorize"
                    authorizationRequestRepository = cookieAuthorizationRequestRepository
                }
                redirectionEndpoint { baseUri = "/v1/auth/oauth2/callback/*" }
                authenticationSuccessHandler = oauth2AuthenticationSuccessHandler
                authenticationFailureHandler = oauth2AuthenticationFailureHandler
            }
            oauth2ResourceServer {
                bearerTokenResolver = cookieBearerTokenResolver
                jwt {
                    jwtAuthenticationConverter = jwtAuthenticationConverter()
                }
                authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
                accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
            }
            addFilterBefore<BearerTokenAuthenticationFilter>(RealtimeTicketAuthenticationFilter(realtimeTicketPort))
            authorizeHttpRequests {
                authorize(HttpMethod.POST, "/v1/auth/desktop/start", permitAll)
                authorize(HttpMethod.POST, "/v1/auth/desktop/exchange", permitAll)
                authorize(HttpMethod.GET, "/v1/auth/desktop/authorize", permitAll)
                authorize(HttpMethod.GET, "/v1/auth/session", permitAll)
                authorize(HttpMethod.POST, "/v1/auth/refresh", permitAll)
                authorize(HttpMethod.POST, "/v1/auth/logout", permitAll)
                authorize("/v1/auth/oauth2/**", permitAll)
                authorize(HttpMethod.GET, "/v1/integrations/*/callback", permitAll)
                // 외부(pyannote)가 부르는 공개 경로라 서명 검증이 유일한 문지기입니다
                authorize(HttpMethod.POST, "/v1/webhooks/pyannote", permitAll)
                authorize(HttpMethod.GET, "/v1/mail/unsubscribe", permitAll)
                authorize(HttpMethod.POST, "/v1/mail/unsubscribe", permitAll)
                authorize(anyRequest, authenticated)
            }
        }
        return http.build()
    }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        val corsProperties = authProperties.cors
        val configuration = CorsConfiguration().apply {
            allowedOrigins = corsProperties.allowedOrigins
            allowedMethods = corsProperties.allowedMethods
            allowedHeaders = corsProperties.allowedHeaders
            allowCredentials = corsProperties.allowCredentials
        }

        return UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/**", configuration)
        }
    }

    private fun jwtAuthenticationConverter(): Converter<Jwt, AbstractAuthenticationToken> = Converter { jwt ->
        val userId = jwt.subject?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("JWT subject가 올바르지 않습니다.")
        UserAuthenticationToken.authenticated(userId, tokenExpiresAt = jwt.expiresAt)
    }
}
