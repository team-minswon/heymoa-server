package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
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
     * **VALUES가 아니라 SELECT인 이유는 하나 남았다 — 채팅이 사라진 뒤의 등록을 0행으로 막는 것.**
     * 릴레이는 오래 사는 스트림이라 대화가 삭제된 뒤에 승인 요청이 도착할 수 있고, 그때 그냥
     * 넣으면 아무도 안 가리키는 행이 요청자 ID와 summary를 담은 채 남는다.
     *
     * **`note_id`를 채우던 이유는 사라졌다.** V18이 노트 삭제 CASCADE를 흉내 내려고 그 컬럼을
     * 달았는데, V30이 `chat_id`에 진짜 FK를 걸면서 배선이 통째로 대체됐다. UNION도 같이 갔다 —
     * `chat_id`가 더 이상 다형 참조가 아니다.
     *
     * FK가 이미 고아를 막지만 이 SELECT를 남긴다. FK 위반은 예외이고 여기서 원하는 것은
     * **0행**이다 — 호출부가 "등록 안 됨"을 정상 결과로 다룬다.
     */
    @Modifying
    @Query(
        value = "insert into agent_chat_approvals " +
            "(id, chat_id, turn_id, requested_by_user_id, tool, summary, args, status, created_at, updated_at) " +
            "select :id, :chatId, :turnId, :requestedByUserId, :tool, :summary, " +
            "cast(:args as jsonb), :status, :now, :now " +
            "from agent_chats c " +
            "where c.id = :chatId " +
            "on conflict (id) do nothing",
        nativeQuery = true,
    )
    fun insertIfAbsent(
        id: String,
        chatId: String,
        turnId: String?,
        requestedByUserId: String,
        tool: String,
        summary: String?,
        args: String?,
        status: String,
        now: Instant,
    ): Int

    fun findFirstByTurnIdAndStatusOrderByCreatedAtDesc(turnId: String, status: ToolApprovalStatus): ToolApproval?

    /**
     * `PENDING` 일 때만 `RESOLVING` 으로 — 승인 중계의 원자적 claim. 전이한 요청만 재개하므로
     * 더블 클릭의 두 번째 요청이 배제된다.
     *
     * **상한 조건이 없다.** 만료를 안 두므로 「오래됐으니 없는 것으로 본다」가 사라졌다 —
     * 좀비 카드는 시간이 아니라 `turn_id` 대조가 막는다 (APP-487).
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING, " +
            "a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING",
    )
    fun claimForResolution(id: String, now: Instant): Int

    /**
     * claim 을 되돌린다. **재개할 자리가 없을 때만 부른다** — 여기서 굳히면 답을 절반 받은 턴이
     * 죽는다. `RESOLVING` 일 때만 도는 조건부 UPDATE라, 그 사이 확정된 것을 되살리지 않는다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApproval a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING, " +
            "a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING",
    )
    fun releaseClaim(id: String, now: Instant): Int
}
