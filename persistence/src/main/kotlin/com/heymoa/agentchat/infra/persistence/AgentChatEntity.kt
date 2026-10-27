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

/** 개인 에이전트 대화의 JPA 매핑이다. 규칙은 도메인 모델 [AgentChat] 이 갖고, 여기는 열과 id 부여만 안다. */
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

    /**
     * `title_ai_requested_at` 은 매핑하지 않는다 — 정산의 조건부 UPDATE 만 쓰고 읽는 쪽이 없다. 매핑하면 이 엔티티의 저장이
     * 그 값을 덮을 수 있다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "title_source", length = 16, nullable = false)
    var titleSource: AgentChatTitleSource = titleSource
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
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
