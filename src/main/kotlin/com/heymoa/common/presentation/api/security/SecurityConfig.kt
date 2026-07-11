package com.heymoa.common.presentation.api.security

import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationFailureHandler
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandler
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.savedrequest.NullRequestCache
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
) {

    @Bean
    @Order(0)
    fun actuatorSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            securityMatcher(EndpointRequest.to("health", "prometheus"))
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
            authorizeHttpRequests {
                authorize("/swagger-ui.html", permitAll)
                authorize("/swagger-ui/**", permitAll)
                authorize("/v3/api-docs/**", permitAll)
                authorize(HttpMethod.POST, "/v1/auth/refresh", permitAll)
                authorize(HttpMethod.POST, "/v1/auth/logout", permitAll)
                authorize("/v1/auth/oauth2/**", permitAll)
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
        val userId = jwt.subject.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("JWT subject가 올바르지 않습니다.")
        UserAuthenticationToken.authenticated(userId)
    }
}
