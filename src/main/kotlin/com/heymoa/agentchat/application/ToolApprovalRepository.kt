package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import java.time.Instant

interface ToolApprovalRepository {
    fun save(approval: ToolApproval): ToolApproval

    fun findById(id: String): ToolApproval?

    /** PENDING일 때만 EXPIRED로 전이(원자적 조건부 UPDATE). 전이했으면 true. */
    fun expireIfPending(id: String): Boolean

    /** threshold 이전에 생성된 PENDING을 모두 EXPIRED로. 정리한 건수를 돌려준다. */
    fun expireStalePending(threshold: Instant): Int
}
