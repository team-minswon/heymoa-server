package com.heymoa.agentchat.presentation.scheduler

import com.heymoa.agentchat.application.FailStaleAgentChatTurnsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AgentChatTurnWatchdogScheduler(private val failStaleAgentChatTurnsService: FailStaleAgentChatTurnsService) {
    @Scheduled(fixedDelayString = "\${agent-chat.turn-watchdog.interval:PT1S}")
    fun run() {
        failStaleAgentChatTurnsService()
    }
}
