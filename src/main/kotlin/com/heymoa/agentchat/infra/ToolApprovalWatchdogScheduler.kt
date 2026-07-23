package com.heymoa.agentchat.infra

import com.heymoa.agentchat.application.ExpireStaleToolApprovalsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 잔존 PENDING 승인 정리 유스케이스를 주기 실행하는 인프라 어댑터. */
@Component
@ConditionalOnProperty(
    prefix = "agent-chat.approval-watchdog",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class ToolApprovalWatchdogScheduler(private val expireStaleToolApprovalsService: ExpireStaleToolApprovalsService) {
    @Scheduled(fixedDelayString = "\${agent-chat.approval-watchdog.interval:PT1M}")
    fun run() {
        expireStaleToolApprovalsService()
    }
}
