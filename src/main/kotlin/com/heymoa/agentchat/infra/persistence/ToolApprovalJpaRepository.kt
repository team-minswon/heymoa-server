package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApproval
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ToolApprovalJpaRepository : JpaRepository<ToolApproval, String> {
    /** PENDING일 때만 EXPIRED로 — 조건부 UPDATE라 동시 확정(resolved tee)과의 last-write-wins가 없다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.EXPIRED, " +
            "a.resolvedAt = :now, a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING",
    )
    fun expireIfPending(id: String, now: Instant): Int

    /**
     * 대기 상한을 넘긴 미확정(PENDING·RESOLVING) 일괄 정리. RESOLVING까지 보는 이유는 claim 직후
     * 프로세스가 죽으면 relay의 finally(PENDING만 만료)가 못 치워 영구 잔존하기 때문이다.
     * 조건부 UPDATE라 그 사이 확정된 row는 건드리지 않는다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.EXPIRED, " +
            "a.resolvedAt = :now, a.updatedAt = :now " +
            "where a.status in (com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING, " +
            "com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING) and a.createdAt < :threshold",
    )
    fun expireStaleUnresolved(threshold: Instant, now: Instant): Int

    /**
     * PENDING일 때만 RESOLVING으로 — 승인 중계의 원자적 claim. 전이한 요청만 AI를 호출하므로
     * 더블 클릭의 두 번째 요청과 검증-호출 사이에 끼어든 만료가 배제된다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING, " +
            "a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING",
    )
    fun claimForResolution(id: String, now: Instant): Int

    /**
     * RESOLVING일 때만 PENDING으로 되돌린다 — 중계가 일시 실패(5xx·네트워크)해 AI에 대기가 그대로
     * 남아 있을 수 있는 경우의 재시도 허용. 조건부라 그 사이 도착한 확정은 덮어쓰지 않는다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING, " +
            "a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING",
    )
    fun releaseClaim(id: String, now: Instant): Int
}
