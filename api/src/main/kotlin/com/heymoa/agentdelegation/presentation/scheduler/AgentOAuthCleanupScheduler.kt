package com.heymoa.agentdelegation.presentation.scheduler

import com.heymoa.agentdelegation.application.CleanupAgentOAuthStorageService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AgentOAuthCleanupScheduler(private val cleanupAgentOAuthStorageService: CleanupAgentOAuthStorageService) {
    @Scheduled(fixedDelayString = "\${agent-oauth.cleanup-interval:PT1H}")
    fun run() {
        cleanupAgentOAuthStorageService()
    }
}
