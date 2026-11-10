package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentChatTurnJpaRepository : JpaRepository<AgentChatTurnEntity, String> {
    /** 대화당 최대 하나다 — `uq_agent_chat_turns_live`가 그것을 보장한다. */
    fun findFirstByChatIdAndStatusIn(chatId: String, statuses: Collection<AgentChatTurnStatus>): AgentChatTurnEntity?

    fun findAllByChatIdInAndStatusIn(
        chatIds: Collection<String>,
        statuses: Collection<AgentChatTurnStatus>,
    ): List<AgentChatTurnEntity>

    /**
     * 워치독이 1초마다 부른다. **상태를 리터럴로 적는다** — 바인드 값으로 넘기면 준비된 문장이 일반 계획으로 굳을 때
     * 부분 인덱스 `uq_agent_chat_turns_live` 의 조건을 증명하지 못해, 턴이 쌓일수록 느려지는 전체 스캔이 된다(운영에서
     * 이 표의 순차 스캔이 초당 한 번꼴로 쌓였다). [AgentChatTurnStatus.LIVE] 와 갈리지 않는지는
     * `AgentChatTurnRepositoryIT` 가 모든 상태로 맞대어 본다.
     */
    @Query(
        "select t from AgentChatTurnEntity t where t.status in (" +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS, " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL)",
    )
    fun findAllLive(): List<AgentChatTurnEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from AgentChatTurnEntity t where t.id = :id")
    fun findForUpdate(id: String): AgentChatTurnEntity?

    /** `ix_agent_chat_turns_chat_created`를 탄다. */
    fun findFirstByChatIdOrderByCreatedAtDescIdDesc(chatId: String): AgentChatTurnEntity?

    /**
     * 확정 전이. `where`에 「아직 안 끝났다」를 함께 건다 — 셋(중지·워치독·리더)이 같은 행을 노려도
     * 한 번만 통과하는 것이 이 조건이다.
     *
     * `live` 를 인자로 받는 이유: 값을 쿼리 문자열에 적으면
     * [AgentChatTurnStatus.LIVE]의 여집합 정의와 갈릴 자리가 하나 더 생긴다. 언제나
     * 그 상수를 넘긴다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = :status, t.failureCode = :failureCode, t.updatedAt = :now " +
            "where t.id = :id and t.status in :live",
    )
    fun settleIfLive(
        id: String,
        status: AgentChatTurnStatus,
        failureCode: TurnFailureCode?,
        now: Instant,
        live: Collection<AgentChatTurnStatus>,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.FAILED, " +
            "t.failureCode = :failureCode, t.updatedAt = :now where t.id = :id " +
            "and t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS " +
            "and t.updatedAt = :observedAt " +
            "and (t.heartbeatToken = :token or (t.heartbeatToken is null and :token is null))",
    )
    fun settleTimeoutIfCurrent(
        id: String,
        observedAt: Instant,
        token: String?,
        failureCode: TurnFailureCode,
        now: Instant,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.heartbeatToken = :token, t.updatedAt = :now " +
            "where t.id = :id and t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS " +
            "and t.updatedAt = :observedAt",
    )
    fun recordHeartbeatToken(id: String, token: String?, observedAt: Instant, now: Instant): Int

    /**
     * 승인 대기에서 실행으로 되돌린다. `WAITING_APPROVAL` 일 때만 돈다 — 이미 끝난 턴에
     * 도구를 실행시키지 않으려는 조건이고, 반환 행수가 그대로 그 판정이다.
     *
     * 좀비 카드를 막는 두 겹 중 둘째다. 첫째는 승인의 `turn_id` 가 지금 도는 턴을 가리키는가다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS, " +
            "t.updatedAt = :now, t.heartbeatToken = null where t.id = :id and t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL",
    )
    fun resumeFromApproval(id: String, now: Instant): Int

    /**
     * 되돌린 것을 다시 승인 대기로. 재개할 자리가 없을 때만 부른다 — 여기서 실패로 굳히면
     * 답을 절반 받은 턴이 죽는다. `IN_PROGRESS` 일 때만 도는 조건부 UPDATE라, 그 사이
     * 취소나 워치독이 굳힌 턴을 되살리지 않는다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL, " +
            "t.updatedAt = :now where t.id = :id and t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS",
    )
    fun backToApproval(id: String, now: Instant): Int
}
