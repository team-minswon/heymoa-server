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
     *
     * **VALUES가 아니라 SELECT인 이유는 둘이다.**
     *
     * 하나는 `note_id`를 채우기 위해서다. 호출부(SSE 릴레이)는 `chatId`만 알고 노트를 모르는데,
     * 이 컬럼이 있어야 노트 삭제의 CASCADE(V18)가 승인 행까지 닿는다.
     *
     * 둘은 **채팅이 사라진 뒤의 등록을 0행으로 막기 위해서다.** 릴레이는 오래 사는 스트림이라
     * 노트가 삭제된 뒤에 승인 요청이 도착할 수 있고, 그때 그냥 넣으면 어느 노트 것인지 모르는
     * 고아 행이 요청자 ID와 summary를 담은 채 남는다.
     *
     * `agent_chats`와 `note_shared_chats`를 UNION하는 것은 `chat_id`가 둘 중 하나를 가리키는
     * 다형 참조라서다. id가 TSID라 두 테이블에서 같은 값이 나올 수 없다.
     */
    @Modifying
    @Query(
        value = "insert into agent_chat_approvals " +
            "(id, chat_id, note_id, requested_by_user_id, tool, summary, status, created_at, updated_at) " +
            "select :id, :chatId, c.note_id, :requestedByUserId, :tool, :summary, :status, :now, :now " +
            "from (select id, note_id from agent_chats " +
            "      union all " +
            "      select id, note_id from note_shared_chats) c " +
            "where c.id = :chatId " +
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
}
