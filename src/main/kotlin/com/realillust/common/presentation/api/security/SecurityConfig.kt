package com.realillust.common.presentation.api.security

import com.realillust.analysis.presentation.api.RateLimitingFilter
import com.realillust.auth.application.AuthProperties
import com.realillust.common.presentation.api.security.apikey.ApiKeyAuthenticationFilter
import com.realillust.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.realillust.common.presentation.api.security.oauth2.OAuth2AuthenticationFailureHandler
import com.realillust.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandler
import com.realillust.idempotency.presentation.api.IdempotencyFilter
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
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
    private val apiKeyAuthenticationFilter: ApiKeyAuthenticationFilter,
    private val rateLimitingFilter: RateLimitingFilter,
    private val idempotencyFilter: IdempotencyFilter,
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
    fun apiKeySecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            securityMatcher("/v1/analyses/**")
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { NullRequestCache() }
            csrf { disable() }
            cors { configurationSource = corsConfigurationSource() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            authorizeHttpRequests {
                authorize(anyRequest, authenticated)
            }
            exceptionHandling {
                authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
                accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
            }
        }
        http.addFilterBefore(apiKeyAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
        http.addFilterAfter(rateLimitingFilter, ApiKeyAuthenticationFilter::class.java)
        http.addFilterAfter(idempotencyFilter, RateLimitingFilter::class.java)
        return http.build()
    }

    @Bean
    @Order(2)
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { NullRequestCache() }
            csrf { disable() }
            cors { configurationSource = corsConfigurationSource() }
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
                authorize(HttpMethod.POST, "/v1/auth/refresh", permitAll)
                authorize(HttpMethod.POST, "/v1/auth/logout", permitAll)
                authorize("/v1/auth/oauth2/**", permitAll)
                authorize(anyRequest, authenticated)
            }
        }
        return http.build()
    }

    private fun jwtAuthenticationConverter(): Converter<Jwt, AbstractAuthenticationToken> = Converter { jwt ->
        val userId = jwt.subject?.toLongOrNull()
            ?: throw IllegalArgumentException("JWT subject가 올바르지 않습니다.")
        UsernamePasswordAuthenticationToken(UserPrincipal(userId), jwt, emptyList())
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
            registerCorsConfiguration(corsProperties.pathPattern, configuration)
        }
    }
}
