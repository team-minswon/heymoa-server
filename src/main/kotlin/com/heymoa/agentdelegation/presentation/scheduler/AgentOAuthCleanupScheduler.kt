package com.heymoa.agentdelegation.presentation.scheduler

import com.heymoa.agentdelegation.application.CleanupUnusedAgentOAuthClientsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 쓰지 않은 외부 에이전트 클라이언트 등록 정리를 주기 실행하는 어댑터. OAuth 가 켜졌을 때만 돈다. */
@Component
@ConditionalOnBooleanProperty("agent-oauth.enabled")
class AgentOAuthCleanupScheduler(
    private val cleanupUnusedAgentOAuthClientsService: CleanupUnusedAgentOAuthClientsService,
) {
    @Scheduled(fixedDelayString = "\${agent-oauth.cleanup-interval:PT1H}")
    fun run() {
        cleanupUnusedAgentOAuthClientsService()
    }
}
