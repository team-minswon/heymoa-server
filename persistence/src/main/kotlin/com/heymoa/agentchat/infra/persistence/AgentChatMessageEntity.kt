package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.NoteState
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/**
 * 표시용 메시지 한 행의 JPA 매핑이다. 규칙은 도메인 모델 [AgentChatMessage] 이 갖는다. 한 번 넣으면 바뀌지 않아 `reflect` 가 없다.
 *
 * `turn_id` 가 nullable 인 이유는 `V31` 전에 만들어진 행뿐이다. 턴을 지워도 이 값만 비워지고 행은 남는다(`ON DELETE SET NULL`).
 * `scope` 는 인덱스를 두지 않는다 — 언제나 `chat_id`로 이미 좁혀진 행을 읽고, 스코프로 메시지를 검색하는 요구가 없다.
 */
@Entity
@Table(name = "agent_chat_messages")
class AgentChatMessageEntity private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    @Column(name = "turn_id", length = 13)
    val turnId: String?,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val role: AgentChatMessageRole,
    @Column(columnDefinition = "TEXT", nullable = false)
    val content: String,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val scope: List<ScopeRef>?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val refs: List<ScopeRef>?,
    @Column(name = "tool_name", length = 100)
    val toolName: String?,
    @Column(name = "tool_decision", length = 20)
    val toolDecision: String?,
    @Column(name = "tool_status", length = 20)
    val toolStatus: String?,
    @Column(name = "tool_url", columnDefinition = "TEXT")
    val toolUrl: String?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "note_states", columnDefinition = "jsonb")
    val noteStates: List<NoteState>?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "tool_card", columnDefinition = "jsonb")
    val toolCard: ApprovalCard?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): AgentChatMessage = AgentChatMessage.restore(
        id = requireNotNull(id) { "저장되지 않은 메시지 엔티티는 도메인 모델로 옮길 수 없습니다" },
        chatId = chatId,
        turnId = turnId,
        role = role,
        content = content,
        scope = scope,
        refs = refs,
        toolName = toolName,
        toolDecision = toolDecision,
        toolStatus = toolStatus,
        toolUrl = toolUrl,
        noteStates = noteStates,
        createdAt = createdAt,
        toolCard = toolCard,
    )

    companion object {
        fun from(message: AgentChatMessage): AgentChatMessageEntity = AgentChatMessageEntity(
            message.chatId,
            message.turnId,
            message.role,
            message.content,
            message.scope,
            message.refs,
            message.toolName,
            message.toolDecision,
            message.toolStatus,
            message.toolUrl,
            message.noteStates,
            message.toolCard,
        )
    }
}
