package com.heymoa.agentdelegation.presentation.scheduler

import com.heymoa.agentdelegation.application.CleanupAgentOAuthStorageService
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 외부 에이전트 OAuth 저장소(인가 기록·등록·등록 시도) 정리를 주기 실행하는 어댑터. OAuth 가 켜졌을 때만 돈다. */
@Component
@ConditionalOnBooleanProperty("agent-oauth.enabled")
class AgentOAuthCleanupScheduler(private val cleanupAgentOAuthStorageService: CleanupAgentOAuthStorageService) {
    @Scheduled(fixedDelayString = "\${agent-oauth.cleanup-interval:PT1H}")
    fun run() {
        cleanupAgentOAuthStorageService()
    }
}
