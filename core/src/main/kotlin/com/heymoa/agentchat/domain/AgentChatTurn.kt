package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 질문 하나에 대한 에이전트 실행 하나. 연결이 아니라 행이다.
 *
 * 연결이 끊겨도 실행은 계속 돈다. 그래서 연결은 이 엔티티 어디에도 안 나온다.
 */
@Entity
@Table(name = "agent_chat_turns")
class AgentChatTurn private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    /**
     * 전이 메서드가 없다. 확정(`COMPLETED`·`FAILED`·`CANCELLED`)은 전부
     * `AgentChatTurnJpaRepository`의 조건부 UPDATE다 — 로드 → 검사 → 저장은 같은 인스턴스
     * 안에서만 유효해서, 워치독과 리더가 각자 로드하면 서로의 검사를 안 지나
     * last-write-wins가 된다.
     *
     * 그 경합이 이 표의 기본값이라(중지·워치독·리더 셋이 같은 행을 노린다) 예외 없이
     * 전부 SQL 이다. [ToolApproval]의 claim 전이가 같은 이유로 같은 모양이다.
     *
     * 여기 도메인 메서드를 남겨 두면 다음 사람이 그것을 쓴다. 불변식이 사는 자리는 SQL이다.
     */
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AgentChatTurnStatus = AgentChatTurnStatus.IN_PROGRESS
        protected set

    /** `FAILED`일 때만 채워진다. */
    @Convert(converter = TurnFailureCodeConverter::class)
    @Column(name = "failure_code", length = 40)
    var failureCode: TurnFailureCode? = null
        protected set

    /** 현재 AI 실행의 생존 키 값. null은 구 AI 또는 새 접수 응답을 기다리는 실행입니다. */
    @Column(name = "heartbeat_token", length = 36)
    var heartbeatToken: String? = null
        protected set

    companion object {
        fun start(chatId: String): AgentChatTurn = AgentChatTurn(chatId)
    }
}
