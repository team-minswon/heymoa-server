package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.AgentDelegationUsageHandler
import com.heymoa.agentdelegation.application.ResolveAgentDelegationHandler
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthProperties
import com.heymoa.common.presentation.api.security.AppResponseWriter
import com.heymoa.common.presentation.api.security.RestAccessDeniedHandler
import com.heymoa.common.presentation.api.security.RestAuthenticationEntryPoint
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.security.web.savedrequest.NullRequestCache
import tools.jackson.databind.ObjectMapper
import java.time.Clock

/**
 * 외부 에이전트가 붙는 `/mcp`. 쿠키 인증과 섞지 않는다 — 에이전트는 쿠키가 아니라 개인 토큰을 들고 오고,
 * 섞으면 브라우저에 로그인된 쿠키만으로 MCP 를 부를 수 있게 된다.
 *
 * 순서는 `/internal`(1) 다음, 외부 에이전트 OAuth 인가 서버(3)와 경로를 가리지 않는 쿠키 체인(4) 앞이다.
 */
@Configuration
class McpSecurityConfig(
    private val resolveHandler: ResolveAgentDelegationHandler,
    private val usageHandler: AgentDelegationUsageHandler,
    private val responseWriter: AppResponseWriter,
    private val authenticationEntryPoint: RestAuthenticationEntryPoint,
    private val accessDeniedHandler: RestAccessDeniedHandler,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val oauthProperties: AgentOAuthProperties,
    private val oauthEndpoints: AgentOAuthEndpoints,
) {
    @Bean
    @Order(2)
    fun mcpSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            securityMatcher(MCP_PATH)
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { NullRequestCache() }
            // 쿠키를 보지 않으므로 CSRF 가 성립하지 않는다. 브라우저에서 오는 요청은 토큰 필터가 Origin 으로 먼저 막는다
            csrf { disable() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            exceptionHandling {
                authenticationEntryPoint = this@McpSecurityConfig.authenticationEntryPoint
                accessDeniedHandler = this@McpSecurityConfig.accessDeniedHandler
            }
            addFilterBefore<UsernamePasswordAuthenticationFilter>(
                AgentTokenAuthenticationFilter(
                    resolveHandler,
                    usageHandler,
                    responseWriter,
                    objectMapper,
                    clock,
                    resourceMetadataUrl = oauthEndpoints.resourceMetadata.takeIf { oauthProperties.enabled },
                ),
            )
            authorizeHttpRequests {
                authorize(anyRequest, authenticated)
            }
        }
        return http.build()
    }

    companion object {
        const val MCP_PATH = "/mcp"
    }
}
