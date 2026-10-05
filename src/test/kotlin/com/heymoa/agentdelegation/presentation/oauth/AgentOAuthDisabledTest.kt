package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.infra.oauth.AgentOAuthStorageConfig
import com.heymoa.agentdelegation.presentation.scheduler.AgentOAuthCleanupScheduler
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.maps.shouldBeEmpty
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.web.SecurityFilterChain

/**
 * 운영은 OAuth 가 꺼진 채 배포된다. 꺼져 있으면 인가 서버 체인과 저장소가 아예 올라오지 않아야 `/mcp`·쿠키 체인이 지금과
 * 같다. 시험 프로필은 켜져 있으므로, 컨텍스트를 하나 더 띄우지 않고 조건만 따로 돌려 본다.
 */
class AgentOAuthDisabledTest :
    DescribeSpec({
        val runner = ApplicationContextRunner()
            .withUserConfiguration(
                AgentOAuthStorageConfig::class.java,
                AgentOAuthSecurityConfig::class.java,
                AgentOAuthCleanupScheduler::class.java,
            )

        listOf("agent-oauth.enabled=false", null).forEach { property ->
            it("${property ?: "값이 없으면"} 인가 서버 체인·저장소·정리 스케줄러가 올라오지 않는다") {
                (property?.let { runner.withPropertyValues(it) } ?: runner).run { context ->
                    context.getBeansOfType(SecurityFilterChain::class.java).shouldBeEmpty()
                    context.getBeansOfType(RegisteredClientRepository::class.java).shouldBeEmpty()
                    context.getBeansOfType(OAuth2AuthorizationService::class.java).shouldBeEmpty()
                    context.getBeansOfType(AgentOAuthCleanupScheduler::class.java).shouldBeEmpty()
                }
            }
        }
    })
