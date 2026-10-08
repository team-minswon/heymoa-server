package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 에이전트 실행 한 행의 JPA 매핑이다. 규칙은 도메인 모델 [AgentChatTurn] 이 갖는다.
 *
 * **`status`·`failureCode`·`heartbeatToken` 은 조건부 UPDATE(`AgentChatTurnJpaRepository`)만 바꾼다.** 도메인 모델에서 옮기는
 * `reflect` 가 없다 — 모델을 `save` 해도 이 열을 덮지 않는다. 처음 넣을 때 `status` 는 `IN_PROGRESS` 다.
 */
@Entity
@Table(name = "agent_chat_turns")
class AgentChatTurnEntity private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AgentChatTurnStatus = AgentChatTurnStatus.IN_PROGRESS
        protected set

    @Convert(converter = TurnFailureCodeConverter::class)
    @Column(name = "failure_code", length = 40)
    var failureCode: TurnFailureCode? = null
        protected set

    @Column(name = "heartbeat_token", length = 36)
    var heartbeatToken: String? = null
        protected set

    fun toDomain(): AgentChatTurn = AgentChatTurn.restore(
        id = requireNotNull(id) { "저장되지 않은 턴 엔티티는 도메인 모델로 옮길 수 없습니다" },
        chatId = chatId,
        status = status,
        failureCode = failureCode,
        heartbeatToken = heartbeatToken,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(turn: AgentChatTurn): AgentChatTurnEntity = AgentChatTurnEntity(turn.chatId)
    }
}
