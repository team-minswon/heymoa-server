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
