package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.Language
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "agent_chats")
class AgentChatEntity private constructor(
    @Column(name = "user_id", length = 13, nullable = false)
    val userId: String,
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
    title: String,
    titleSource: AgentChatTitleSource,
    @Column(length = 2, updatable = false)
    val language: String?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = AgentChat.MAX_TITLE_LENGTH, nullable = false)
    var title: String = title
        protected set

    /** `title_ai_requested_at` 은 매핑하지 않습니다. 조건부 UPDATE 만 쓰는 열이라 매핑하면 이 엔티티의 저장이 그 값을 덮을 수 있습니다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "title_source", length = 16, nullable = false)
    var titleSource: AgentChatTitleSource = titleSource
        protected set

    fun reflect(chat: AgentChat) {
        title = chat.title
        titleSource = chat.titleSource
    }

    fun toDomain(): AgentChat = AgentChat.restore(
        id = requireNotNull(id) { "저장되지 않은 대화 엔티티는 도메인 모델로 옮길 수 없습니다" },
        userId = userId,
        workspaceId = workspaceId,
        title = title,
        titleSource = titleSource,
        createdAt = createdAt,
        updatedAt = updatedAt,
        language = language?.let(Language::of),
    )

    companion object {
        fun from(chat: AgentChat): AgentChatEntity =
            AgentChatEntity(chat.userId, chat.workspaceId, chat.title, chat.titleSource, chat.language?.code)
    }
}
