package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import org.springframework.data.domain.Limit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentChatTurnJpaRepository : JpaRepository<AgentChatTurn, String> {
    /** 대화당 최대 하나다 — `uq_agent_chat_turns_live`가 그것을 보장한다. */
    fun findFirstByChatIdAndStatusIn(chatId: String, statuses: Collection<AgentChatTurnStatus>): AgentChatTurn?

    fun findAllByStatus(status: AgentChatTurnStatus): List<AgentChatTurn>

    /** `ix_agent_chat_turns_chat_created`를 탄다. */
    fun findFirstByChatIdOrderByCreatedAtDescIdDesc(chatId: String): AgentChatTurn?

    /**
     * 진전 없는 `IN_PROGRESS`의 id만 먼저 뽑는다. 굳히는 것은 행마다 [settleIfLive]가 하는데,
     * **그래야 각 턴의 terminal 이벤트 발행권이 그 턴의 조건부 UPDATE로 정해진다** — 일괄
     * UPDATE로 한 번에 걷으면 그 사이 취소가 굳힌 턴까지 "내가 걷었다"로 세게 된다.
     *
     * 좀비는 드물어서 행 수가 작다. 상한을 두어 tick 하나가 폭주하지 않게 한다.
     */
    @Query(
        "select t.id from AgentChatTurn t where t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS and t.updatedAt < :threshold",
    )
    fun findStaleIds(threshold: Instant, limit: Limit): List<String>

    /**
     * 확정 전이. **`where`에 「아직 안 끝났다」를 함께 건다** — 그 조건이 이 이슈의 핵심 한 줄이다.
     *
     * `live` 를 인자로 받는 이유: 값을 쿼리 문자열에 적으면
     * [AgentChatTurnStatus.LIVE]의 여집합 정의와 갈릴 자리가 하나 더 생긴다. 언제나
     * 그 상수를 넘긴다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurn t set t.status = :status, t.failureCode = :failureCode, t.updatedAt = :now " +
            "where t.id = :id and t.status in :live",
    )
    fun settleIfLive(
        id: String,
        status: AgentChatTurnStatus,
        failureCode: TurnFailureCode?,
        now: Instant,
        live: Collection<AgentChatTurnStatus>,
    ): Int

    /**
     * "아직 살아 있다"만 찍는다. 엔티티를 고쳐 저장하지 않는 이유: `@LastModifiedDate`는
     * **필드가 바뀔 때만** 돈다. 같은 값으로 다시 저장하면 UPDATE 자체가 안 나가
     * `updated_at`이 안 밀리고, 워치독이 「마지막 진전 이후」를 재는 근거가 사라진다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurn t set t.updatedAt = :now " +
            "where t.id = :id and t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS",
    )
    fun touchIfInProgress(id: String, now: Instant): Int

    /**
     * 워치독 전용 확정. **`updated_at < :threshold` 를 여기서 다시 본다.**
     *
     * 후보를 읽은 뒤 확정하기까지의 틈에 릴레이가 `touch` 로 진전을 찍을 수 있다. 상태만 보고
     * 굳히면 **방금 살아난 정상 턴을 죽인다** — 후보 선정과 전이가 원자적이어야 한다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurn t set " +
            "t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.FAILED, " +
            "t.failureCode = com.heymoa.agentchat.domain.TurnFailureCode.TURN_TIMEOUT, " +
            "t.updatedAt = :now " +
            "where t.id = :id " +
            "and t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS " +
            "and t.updatedAt < :threshold",
    )
    fun failIfStillStale(id: String, threshold: Instant, now: Instant): Int

    /**
     * 승인 대기에서 실행으로 되돌린다. **`WAITING_APPROVAL` 일 때만 돈다** — 이미 끝난 턴에
     * 도구를 실행시키지 않으려는 조건이고, 반환 행수가 그대로 그 판정이다.
     *
     * **좀비 카드를 막는 두 겹 중 둘째다.** 첫째는 승인의 `turn_id` 가 지금 도는 턴을 가리키는가,
     * 둘째가 이것이다 — 만료가 없어서 상태만으로는 「눌러도 되는가」를 못 가린다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurn t set t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS, " +
            "t.updatedAt = :now where t.id = :id and t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL",
    )
    fun resumeFromApproval(id: String, now: Instant): Int

    /**
     * 되돌린 것을 다시 승인 대기로. **재개할 자리가 없을 때만 부른다** — 여기서 실패로 굳히면
     * **답을 절반 받은 턴이 죽는다.** `IN_PROGRESS` 일 때만 도는 조건부 UPDATE라, 그 사이
     * 취소나 워치독이 굳힌 턴을 되살리지 않는다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurn t set t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL, " +
            "t.updatedAt = :now where t.id = :id and t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS",
    )
    fun backToApproval(id: String, now: Instant): Int
}
