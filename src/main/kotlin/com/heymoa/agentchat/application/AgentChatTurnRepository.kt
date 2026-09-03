package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import java.time.Instant

/**
 * 턴의 상태 전이는 **전부 조건부 UPDATE**다. 엔티티에 전이 메서드를 두지 않는 이유가
 * [com.heymoa.agentchat.domain.AgentChatTurn]에 있다.
 */
interface AgentChatTurnRepository {
    fun save(turn: AgentChatTurn): AgentChatTurn

    fun findById(id: String): AgentChatTurn?

    /** 이 대화에서 아직 안 끝난 턴. 대화당 최대 하나다(`uq_agent_chat_turns_live`). */
    fun findLiveByChatId(chatId: String): AgentChatTurn?

    /**
     * 이 대화의 **마지막** 턴(확정 여부 무관). 화면이 「앞 답이 실패했다」 배너를 그리는 근거다.
     * 도는 턴이 있으면 그것이 곧 마지막 턴이라 `activeTurn`과 같은 행을 가리킨다 —
     * 브라우저는 `turnId`로 둘을 겹쳐 읽는다.
     */
    fun findLatestByChatId(chatId: String): AgentChatTurn?

    /** 워치독이 매 tick 보는 것. `ix_agent_chat_turns_stale` 의 부분 인덱스 조건과 같은 집합이다. */
    fun findAllInProgress(): List<AgentChatTurn>

    /**
     * "아직 살아 있다"만 찍는다. `IN_PROGRESS`일 때만 도는 조건부 UPDATE라 이미 확정된 턴을
     * 되살리지 않는다.
     *
     * **0행이 곧 신호다**: 워치독·취소가 이 턴을 밖에서 이미 끝냈다는 뜻이라, 릴레이가 그것을
     * 보고 나간다. 「밖에서 끝났나」를 묻는 쿼리를 따로 안 쓴다.
     */
    fun touch(id: String, now: Instant): Int

    /**
     * 확정 전이. 실제로 굳혔으면 `true`, 이미 확정돼 있었으면 `false`.
     *
     * 돌려주는 값이 **terminal 이벤트를 누가 쏘나**를 정한다. `false`면 남이 먼저 굳혔고
     * 그쪽이 자기 이벤트를 이미 쐈다는 뜻이라, 여기서 또 쏘면 화면에 실패와 취소가 둘 다 뜬다.
     */
    fun settle(id: String, status: AgentChatTurnStatus, failureCode: TurnFailureCode?, now: Instant): Boolean

    /**
     * [threshold] 이후로 진전이 없는 `IN_PROGRESS`를 `FAILED(TURN_TIMEOUT)`로 정리하고,
     * **실제로 굳힌 턴만** 돌려준다.
     *
     * 건수가 아니라 행을 주는 이유: 걷은 쪽이 terminal 이벤트를 쏴야 한다. 안 쏘면 붙어 있던
     * 구독자가 하트비트만 받으며 절대 상한까지 스피너를 본다.
     *
     * **`WAITING_APPROVAL`은 대상이 아니다.** 사람이 30분 뒤에 눌러도 정상이라 부분 인덱스가
     * `IN_PROGRESS`만 잡는다.
     */
    fun failStale(threshold: Instant, now: Instant): List<AgentChatTurn>

    /**
     * 승인 대기 → 실행. **`WAITING_APPROVAL` 일 때만 돈다** — 반환값이 곧 「지금 눌러도 되는가」다.
     * 만료가 없어서 승인 상태만으로는 그것을 못 가린다 (APP-487).
     */
    fun resumeFromApproval(id: String, now: Instant): Boolean

    /** 실행 → 승인 대기. **재개할 자리가 없을 때만** 부른다. 굳히면 답을 절반 받은 턴이 죽는다. */
    fun backToApproval(id: String, now: Instant): Boolean
}
