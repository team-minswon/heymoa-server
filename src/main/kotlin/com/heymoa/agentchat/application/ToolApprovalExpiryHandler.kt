package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 대기 상한을 넘긴 미확정(PENDING·RESOLVING) 승인의 만료 전이. 조건부 벌크 UPDATE라 스트림의 동시
 * 확정과 last-write-wins가 생기지 않는다.
 */
@Component
class ToolApprovalExpiryHandler(private val toolApprovalRepository: ToolApprovalRepository, private val clock: Clock) {
    /** 만료시킨 건수를 돌려준다. */
    fun expireStale(): Int =
        toolApprovalRepository.expireStaleUnresolved(clock.instant().minus(ToolApproval.WAIT_TIMEOUT))
}
