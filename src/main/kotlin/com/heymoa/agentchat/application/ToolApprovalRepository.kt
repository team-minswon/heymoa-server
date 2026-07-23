package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import java.time.Instant

interface ToolApprovalRepository {
    fun save(approval: ToolApproval): ToolApproval

    fun findById(id: String): ToolApproval?

    /** PENDING일 때만 EXPIRED로 전이(원자적 조건부 UPDATE). 전이했으면 true. */
    fun expireIfPending(id: String): Boolean

    /** threshold 이전에 생성된 미확정(PENDING·RESOLVING)을 모두 EXPIRED로. 정리한 건수를 돌려준다. */
    fun expireStaleUnresolved(threshold: Instant): Int

    /** PENDING일 때만 RESOLVING으로 전이(원자적 claim). 전이했으면 true — 이 요청만 AI를 호출한다. */
    fun claimForResolution(id: String): Boolean

    /** RESOLVING일 때만 PENDING으로 되돌린다(중계 일시 실패의 재시도 허용). */
    fun releaseClaim(id: String)
}
