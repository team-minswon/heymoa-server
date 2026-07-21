package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "agent_chats")
class AgentChat private constructor(
    @Column(name = "user_id", length = 13, nullable = false)
    val userId: String,
    @Column(name = "note_id", length = 13)
    val noteId: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_TITLE_LENGTH, nullable = false)
    var title: String = DEFAULT_TITLE
        protected set

    init {
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
        noteId?.let { require(it.length == 13) { "노트 ID는 13자리여야 합니다." } }
    }

    fun updateTitle(title: String?) {
        this.title = normalizeTitle(title)
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        private const val DEFAULT_TITLE = "새 대화"

        fun create(userId: String, noteId: String?, title: String?): AgentChat =
            AgentChat(userId, noteId).apply { updateTitle(title) }

        private fun normalizeTitle(value: String?): String {
            val trimmed = value?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT_TITLE
            require(trimmed.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return trimmed
        }
    }
}
