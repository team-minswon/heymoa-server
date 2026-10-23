package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import java.time.Instant

/**
 * 턴의 상태 전이는 전부 조건부 UPDATE다. 엔티티에 전이 메서드를 두지 않는 이유가
 * [com.heymoa.agentchat.domain.AgentChatTurn]에 있다.
 */
interface AgentChatTurnRepository {
    fun save(turn: AgentChatTurn): AgentChatTurn

    fun findById(id: String): AgentChatTurn?

    /** 이 대화에서 아직 안 끝난 턴. 대화당 최대 하나다(`uq_agent_chat_turns_live`). */
    fun findLiveByChatId(chatId: String): AgentChatTurn?

    /** 여러 대화의 살아 있는 턴. 대화 일괄 삭제가 취소 키를 걸 턴을 한 번에 읽는다. */
    fun findAllLiveByChatIds(chatIds: Collection<String>): List<AgentChatTurn>

    /**
     * 이 대화의 마지막 턴(확정 여부 무관). 화면이 「앞 답이 실패했다」 배너를 그리는 근거다.
     * 도는 턴이 있으면 그것이 곧 마지막 턴이라 `activeTurn`과 같은 행을 가리킨다 —
     * 브라우저는 `turnId`로 둘을 겹쳐 읽는다.
     */
    fun findLatestByChatId(chatId: String): AgentChatTurn?

    /** 워치독이 매 tick 보는 것. `uq_agent_chat_turns_live` 의 부분 인덱스 조건과 같은 집합이다. */
    fun findAllLive(): List<AgentChatTurn>

    /** 되돌리기가 중지 · 워치독과 같은 행을 두고 줄 선다. 트랜잭션 안에서만 부른다. */
    fun findByIdForUpdate(id: String): AgentChatTurn?

    /** 접수 전에 거절된 턴만 지운다. 확정된 턴은 `lastTurn` 이 읽으므로 지우지 않는다. */
    fun delete(id: String)

    /**
     * 확정 전이. 실제로 굳혔으면 `true`, 이미 확정돼 있었으면 `false`.
     *
     * 돌려주는 값이 행을 누가 쓰나를 정한다. `false`면 남이 먼저 굳혔고 그쪽이 행과 종료
     * 프레임을 이미 냈다는 뜻이라, 여기서 또 내면 두 벌이 된다.
     */
    fun settle(id: String, status: AgentChatTurnStatus, failureCode: TurnFailureCode?, now: Instant): Boolean

    /** 읽은 실행과 시각이 그대로이고 승인 대기가 아닌 턴만 timeout으로 굳힙니다. */
    fun settleTimeoutIfCurrent(id: String, updatedAt: Instant, heartbeatToken: String?, now: Instant): Boolean

    /** 접수 전에 읽은 실행 시각이 그대로인 턴에만 생존 token을 저장합니다. */
    fun recordHeartbeatToken(id: String, token: String?, observedAt: Instant, now: Instant): Boolean

    /**
     * 승인 대기 → 실행. `WAITING_APPROVAL` 일 때만 돈다 — 반환값이 곧 「지금 눌러도 되는가」다.
     */
    fun resumeFromApproval(id: String, now: Instant): Boolean

    /** 실행 → 승인 대기. 재개할 자리가 없을 때만 부른다. 굳히면 답을 절반 받은 턴이 죽는다. */
    fun backToApproval(id: String, now: Instant): Boolean
}
