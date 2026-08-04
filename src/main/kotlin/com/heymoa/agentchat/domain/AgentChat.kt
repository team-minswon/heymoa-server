package com.heymoa.agentchat.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "agent_chats")
class AgentChat private constructor(
    @Column(name = "user_id", length = 13, nullable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val scope: AgentChatScope,
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
    @Column(name = "note_id", length = 13)
    val noteId: String?,
    title: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_TITLE_LENGTH, nullable = false)
    var title: String = normalizeTitle(title)
        protected set

    /** 대상별 활성 세션 표시 — 새 대화 시작 시 같은 대상의 기존 세션만 false로 전환된다. */
    @Column(nullable = false)
    var active: Boolean = true
        protected set

    init {
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
        when (scope) {
            AgentChatScope.NOTE -> require(noteId?.length == 13) { "노트 ID는 13자리여야 합니다." }
            AgentChatScope.WORKSPACE -> require(noteId == null) { "워크스페이스 스코프는 노트를 가질 수 없습니다." }
        }
    }

    fun updateTitle(title: String?) {
        this.title = normalizeTitle(title)
    }

    fun deactivate() {
        active = false
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        private const val DEFAULT_TITLE = "새 대화"

        fun createWorkspaceScope(userId: String, workspaceId: String, title: String?): AgentChat =
            AgentChat(userId, AgentChatScope.WORKSPACE, workspaceId, null, title)

        fun createNoteScope(userId: String, workspaceId: String, noteId: String, title: String?): AgentChat =
            AgentChat(userId, AgentChatScope.NOTE, workspaceId, noteId, title)

        private fun normalizeTitle(value: String?): String {
            val normalized = value?.let(::singleLine).orEmpty()
            if (normalized.isEmpty()) return DEFAULT_TITLE
            require(normalized.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return normalized
        }
    }
}
