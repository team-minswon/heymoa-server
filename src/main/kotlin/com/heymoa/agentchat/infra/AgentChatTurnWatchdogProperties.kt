package com.heymoa.agentchat.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("agent-chat.turn-watchdog")
data class AgentChatTurnWatchdogProperties(
    val heartbeatEnabled: Boolean = false,
    val livenessWindow: Duration = Duration.ofSeconds(60),
) {
    init {
        require(!livenessWindow.isNegative && !livenessWindow.isZero)
    }
}
