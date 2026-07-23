package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ToolApprovalJpaRepository : JpaRepository<ToolApproval, String> {
    fun findAllByChatIdAndStatus(chatId: String, status: ToolApprovalStatus): List<ToolApproval>

    /** PENDING일 때만 EXPIRED로 — 조건부 UPDATE라 동시 확정(resolved tee)과의 last-write-wins가 없다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.EXPIRED, " +
            "a.resolvedAt = :now, a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING",
    )
    fun expireIfPending(id: String, now: Instant): Int
}
