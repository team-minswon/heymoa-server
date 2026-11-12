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
     * 랩(`dev`)에서 설정 진단 두 개를 인증 없이 연다. **여는 것을 여기 이름으로 적는다.**
     *
     * `toAnyEndpoint()` 를 쓰지 않는다. 그건 「지금 web 에 노출된 것 전부」라서 문이
     * `management.endpoints.web.exposure.include` 한 줄로 옮겨 간다 — 누가 디버깅하려고
     * 거기에 `heapdump` 를 더하는 순간 **인증 없이 받아 갈 수 있는 힙 덤프**가 된다.
     * 힙에는 JWT 시크릿·DB 암호·OAuth 시크릿이 그대로 있다. yml 한 줄이 그걸 정하면 안 된다.
     * 여기 적힌 이름만 열리므로, 늘리려면 Kotlin 을 고쳐야 하고 그건 리뷰를 지난다.
     *
     * 값은 안 나간다 — `management.endpoint.env.show-values` 가 기본 `NEVER` 라 전부
     * `******` 이고, 우리가 보려는 것은 **키가 어느 PropertySource 에서 왔는가**다.
     * `printenv` 로는 스프링이 그 키를 알아들었는지 알 수 없다.
     *
     * 포트를 가른다고 이 체인을 피해 가지 않는다 — `ServletManagementChildContextConfiguration`
     * 이 부모의 `springSecurityFilterChain` 을 자식 컨텍스트에 `DelegatingFilterProxy` 로
     * 다시 등록한다. **그래서 이 빈 없이는 8081 의 `/actuator/env` 도 401 이다** (APP-640).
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

    /**
     * heymoa-ai 전용 내부 경로. 쿠키 인증과 무관하므로 oauth2 설정을 걸지 않고
     * [InternalTokenAuthenticationFilter]가 세운 인증만 본다 — **기본값은 차단**이라
     * 새 internal 엔드포인트가 자동으로 보호된다.
     */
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

    // 1 은 `/internal`, 2 는 외부 에이전트 `/mcp`(`McpSecurityConfig`), 3 은 외부 에이전트 OAuth 인가 서버
    // (`AgentOAuthSecurityConfig`, 켜졌을 때만). 경로를 가리지 않는 이 체인이 맨 끝이어야 한다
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
            // 소켓 핸드셰이크의 연결 티켓(APP-1546). 티켓이 있으면 쿠키 리졸버가 쿠키를 건너뛰어 bearer 필터는 아무것도 안 한다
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
                // 외부(pyannote)가 부른다. internal 체인은 토큰 필터가 막으므로 여기다.
                // **서명 검증이 유일한 문지기다** — 경로가 공개라 아무나 POST 할 수 있다
                authorize(HttpMethod.POST, "/v1/webhooks/pyannote", permitAll)
                // 메일 수신거부(APP-1311). 로그인 없이 메일 앱과 확인 화면이 부른다. **서명 토큰이 유일한 문지기다**
                authorize(HttpMethod.GET, "/v1/mail/unsubscribe", permitAll)
                authorize(HttpMethod.POST, "/v1/mail/unsubscribe", permitAll)
                // 결제 카드 인증 callback(PRO-75). 로그인이 만료돼도 받는다. state 는 등록 하나를 가리킬 뿐 권한이 아니다.
                // 이 두 경로만 연다 — `/v1/billing/**` 를 열지 않는다
                // 페이플은 결과를 POST 폼으로 돌려보낸다(APP-1585). 두 경로 모두 GET·POST 를 받는다
                authorize("/v1/billing/returns/success", permitAll)
                authorize("/v1/billing/returns/fail", permitAll)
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
