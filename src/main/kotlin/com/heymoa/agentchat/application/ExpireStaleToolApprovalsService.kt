package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 대기 상한(300초)을 넘긴 PENDING 승인을 EXPIRED로 정리한다. relay의 finally 정리는 프로세스가
 * 배포·강제 종료로 죽으면 실행되지 않아 row가 영구 PENDING으로 남는다 — 그 안전망이다.
 * 스케줄러가 주기 호출한다.
 */
@Service
class ExpireStaleToolApprovalsService(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke() {
        val expired = toolApprovalRepository.expireStalePending(clock.instant().minus(ToolApproval.WAIT_TIMEOUT))
        if (expired > 0) log.info("대기 상한을 넘긴 승인 {}건을 EXPIRED로 정리했다.", expired)
    }
}
