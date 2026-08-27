package com.heymoa.agentchat.infra

import com.heymoa.agentchat.application.FailStaleAgentChatTurnsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 좀비 턴 정리 유스케이스를 주기 실행하는 인프라 어댑터.
 *
 * tick 주기는 **회복 지연 허용치**만 본다 — 얼마나 오래 스피너가 도는지는
 * [FailStaleAgentChatTurnsService.STALE_WINDOW] 가 정하고, 여기는 그 뒤 얼마나 빨리
 * 알아채는지다.
 */
@Component
@ConditionalOnProperty(
    prefix = "agent-chat.turn-watchdog",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class AgentChatTurnWatchdogScheduler(private val failStaleAgentChatTurnsService: FailStaleAgentChatTurnsService) {
    @Scheduled(fixedDelayString = "\${agent-chat.turn-watchdog.interval:PT1M}")
    fun run() {
        failStaleAgentChatTurnsService()
    }
}
