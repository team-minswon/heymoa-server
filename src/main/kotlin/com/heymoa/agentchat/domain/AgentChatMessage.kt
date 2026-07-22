package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "agent_chat_messages")
class AgentChatMessage private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val role: AgentChatMessageRole,
    @Column(columnDefinition = "TEXT", nullable = false)
    val content: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(chatId.length == 13) { "채팅 ID는 13자리여야 합니다." }
        require(content.isNotBlank()) { "메시지 내용은 비어 있을 수 없습니다." }
    }

    companion object {
        fun create(chatId: String, role: AgentChatMessageRole, content: String): AgentChatMessage =
            AgentChatMessage(chatId, role, content)
    }
}
