package com.heymoa.agentchat.application

import com.heymoa.agentchat.infra.AgentChatMetrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 대기 상한(300초)을 넘긴 PENDING 승인을 EXPIRED로 정리한다. relay의 finally 정리는 프로세스가
 * 배포·강제 종료로 죽으면 실행되지 않아 row가 영구 PENDING으로 남는다 — 그 안전망이다.
 * 스케줄러가 주기 호출한다.
 */
@Service
class ExpireStaleToolApprovalsService(
    private val toolApprovalExpiryHandler: ToolApprovalExpiryHandler,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke() {
        val expired = toolApprovalExpiryHandler.expireStale()
        // 스트림 종료 정리와 갈라 센다. 여기서 잡히는 것은 relay의 finally가 실행되지 못했다는
        // 뜻이라, 이쪽만 튀면 원인이 승인 UX가 아니라 프로세스 종료(배포·OOM)다.
        metrics.approvalExpired(AgentChatMetrics.EXPIRY_SOURCE_WATCHDOG, expired)
        if (expired > 0) log.info("대기 상한을 넘긴 승인 {}건을 EXPIRED로 정리했다.", expired)
    }
}
