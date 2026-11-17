package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.AgentDelegationUsageHandler
import com.heymoa.agentdelegation.application.ResolveAgentDelegationHandler
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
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

@Configuration
class McpSecurityConfig(
    private val resolveHandler: ResolveAgentDelegationHandler,
    private val usageHandler: AgentDelegationUsageHandler,
    private val responseWriter: AppResponseWriter,
    private val authenticationEntryPoint: RestAuthenticationEntryPoint,
    private val accessDeniedHandler: RestAccessDeniedHandler,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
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
                    resourceMetadataUrl = oauthEndpoints.resourceMetadata,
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
