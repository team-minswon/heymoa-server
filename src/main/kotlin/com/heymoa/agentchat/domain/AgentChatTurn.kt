package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 질문 하나에 대한 에이전트 실행 하나. **연결이 아니라 행이다.**
 *
 * 지금까지 턴은 HTTP 연결 그 자체였다 — 탭을 닫으면 답이 통째로 사라졌다. 행으로 만들면
 * 연결이 끊겨도 실행은 계속 돈다. **연결은 이 엔티티 어디에도 안 나온다** — 그게 요점이다.
 */
@Entity
@Table(name = "agent_chat_turns")
class AgentChatTurn private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    /**
     * 이 턴이 번호 블록을 떼기 직전의 대화 커서. 재진입이 여기서부터 이어받는다.
     * **이 이슈는 자리까지다** — 발급도 소비도 APP-485 것이라 지금은 언제나 0이다.
     */
    @Column(name = "start_seq", nullable = false)
    val startSeq: Long,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    /**
     * **전이 메서드가 없다.** 확정(`COMPLETED`·`FAILED`·`CANCELLED`)과 진전 표시는 전부
     * `AgentChatTurnJpaRepository`의 조건부 UPDATE다 — 로드 → 검사 → 저장은 같은 인스턴스
     * 안에서만 유효해서, 워치독과 릴레이가 각자 로드하면 서로의 검사를 안 지나
     * last-write-wins가 된다.
     *
     * 그 경합이 이 표의 **기본값**이라(취소·워치독·릴레이 셋이 같은 행을 노린다) 예외가 아니라
     * 전부를 SQL로 옮겼다. [ToolApproval]의 `EXPIRED` 전이가 같은 이유로 같은 모양이다.
     *
     * 여기 도메인 메서드를 남겨 두면 다음 사람이 그것을 쓴다. **불변식이 사는 자리는 SQL이다.**
     */
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AgentChatTurnStatus = AgentChatTurnStatus.IN_PROGRESS
        protected set

    /** `FAILED`일 때만 채워진다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "failure_code", length = 40)
    var failureCode: TurnFailureCode? = null
        protected set

    init {
        require(chatId.length == 13) { "채팅 ID는 13자리여야 합니다." }
        require(startSeq >= 0) { "시작 seq는 0 이상이어야 합니다." }
    }

    companion object {
        fun start(chatId: String, startSeq: Long = 0): AgentChatTurn = AgentChatTurn(chatId, startSeq)
    }
}
