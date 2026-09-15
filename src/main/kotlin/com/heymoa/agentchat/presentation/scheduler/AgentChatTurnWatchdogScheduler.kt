package com.heymoa.agentchat.presentation.scheduler

import com.heymoa.agentchat.application.FailStaleAgentChatTurnsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 워치독을 주기 실행하는 어댑터.
 *
 * 1초인 이유: 브라우저가 없을 때 `message_end` 를 정산하는 손이 이것뿐이라, 이 주기가 곧
 * 「탭을 닫은 답이 히스토리에 나타나기까지」다. 비용은 인스턴스당 SELECT 하나 + 도는 턴 수만큼
 * `XREVRANGE` 다.
 */
@Component
@ConditionalOnProperty(
    prefix = "agent-chat.turn-watchdog",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class AgentChatTurnWatchdogScheduler(private val failStaleAgentChatTurnsService: FailStaleAgentChatTurnsService) {
    @Scheduled(fixedDelayString = "\${agent-chat.turn-watchdog.interval:PT1S}")
    fun run() {
        failStaleAgentChatTurnsService()
    }
}
