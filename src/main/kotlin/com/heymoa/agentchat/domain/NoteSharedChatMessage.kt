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
@Table(name = "note_shared_chat_messages")
class NoteSharedChatMessage private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val role: NoteSharedChatMessageRole,
    @Column(name = "author_user_id", length = 13)
    val authorUserId: String?,
    @Column(columnDefinition = "TEXT", nullable = false)
    val content: String,
    @Column(name = "tool_name", length = 100)
    val toolName: String?,
    @Column(name = "tool_decision", length = 20)
    val toolDecision: String?,
    @Column(name = "tool_status", length = 20)
    val toolStatus: String?,
    @Column(name = "tool_url", columnDefinition = "TEXT")
    val toolUrl: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(chatId.length == 13) { "채팅 ID는 13자리여야 합니다." }
        require(content.isNotBlank()) { "메시지 내용은 비어 있을 수 없습니다." }
        when (role) {
            NoteSharedChatMessageRole.USER -> {
                require(authorUserId?.length == 13) { "USER 메시지는 authorUserId가 필수입니다." }
                require(toolName == null && toolDecision == null && toolStatus == null && toolUrl == null) {
                    "USER/ASSISTANT 메시지는 tool* 필드를 가질 수 없습니다."
                }
            }

            NoteSharedChatMessageRole.ASSISTANT -> {
                require(authorUserId == null) { "ASSISTANT 메시지는 authorUserId를 가질 수 없습니다." }
                require(toolName == null && toolDecision == null && toolStatus == null && toolUrl == null) {
                    "USER/ASSISTANT 메시지는 tool* 필드를 가질 수 없습니다."
                }
            }

            NoteSharedChatMessageRole.TOOL -> {
                require(authorUserId == null) { "TOOL 메시지는 authorUserId를 가질 수 없습니다." }
                require(!toolName.isNullOrBlank()) { "TOOL 메시지는 toolName이 필수입니다." }
            }
        }
    }

    companion object {
        fun create(
            chatId: String,
            role: NoteSharedChatMessageRole,
            authorUserId: String?,
            content: String,
        ): NoteSharedChatMessage = NoteSharedChatMessage(chatId, role, authorUserId, content, null, null, null, null)

        fun createTool(
            chatId: String,
            content: String,
            toolName: String,
            toolDecision: String?,
            toolStatus: String?,
            toolUrl: String?,
        ): NoteSharedChatMessage = NoteSharedChatMessage(
            chatId,
            NoteSharedChatMessageRole.TOOL,
            null,
            content,
            toolName,
            toolDecision,
            toolStatus,
            toolUrl,
        )
    }
}
