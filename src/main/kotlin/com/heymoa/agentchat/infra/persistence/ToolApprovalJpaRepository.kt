package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApproval
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ToolApprovalJpaRepository : JpaRepository<ToolApproval, String> {
    /**
     * 없을 때만 등록 — 동시 도착의 PK 충돌을 예외 대신 0행으로 만든다. native로 쓰는 이유는 JPQL에
     * INSERT ... ON CONFLICT가 없어서다. 감사 필드는 AuditingEntityListener가 persist 시점에만
     * 채우므로 여기서 직접 넣는다.
     */
    @Modifying
    @Query(
        value = "insert into agent_chat_approvals " +
            "(id, chat_id, requested_by_user_id, tool, summary, status, created_at, updated_at) " +
            "values (:id, :chatId, :requestedByUserId, :tool, :summary, :status, :now, :now) " +
            "on conflict (id) do nothing",
        nativeQuery = true,
    )
    fun insertIfAbsent(
        id: String,
        chatId: String,
        requestedByUserId: String,
        tool: String,
        summary: String?,
        status: String,
        now: Instant,
    ): Int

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
     * PENDING이고 대기 상한 안일 때만 RESOLVING으로 — 승인 중계의 원자적 claim. 전이한 요청만 AI를
     * 호출하므로 더블 클릭의 두 번째 요청과 검증-호출 사이에 끼어든 만료가 배제된다.
     *
     * createdAt까지 여기서 보는 이유: 호출부의 상한 검사는 노트 행 락을 기다리기 **전**에 읽은
     * 스냅샷이라, 회의 종료가 락을 오래 쥐면 그 사이 상한을 넘길 수 있다. watchdog이 아직 안 돌았으면
     * status는 여전히 PENDING이므로 상태만 보는 claim은 만료된 승인을 통과시킨다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING, " +
            "a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING " +
            "and a.createdAt > :staleBefore",
    )
    fun claimForResolution(id: String, staleBefore: Instant, now: Instant): Int

    /**
     * 그 노트의 개인·공유 채팅에 달린 승인 행을 지운다.
     *
     * native인 이유는 `chat_id`가 `agent_chats`와 `note_shared_chats` 둘을 가리키는 다형 참조라
     * JPQL로 엮을 연관이 없어서다. 같은 이유로 FK도 없고, 그래서 V18의 CASCADE가 여기까지 못 온다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        value = "delete from agent_chat_approvals where chat_id in (" +
            "select id from agent_chats where note_id = :noteId " +
            "union all " +
            "select id from note_shared_chats where note_id = :noteId)",
        nativeQuery = true,
    )
    fun deleteByNoteId(noteId: String): Int
}
