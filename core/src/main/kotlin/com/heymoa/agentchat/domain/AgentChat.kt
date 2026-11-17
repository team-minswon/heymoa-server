package com.heymoa.agentchat.domain

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.singleLine
import java.time.Instant

class AgentChat private constructor(
    val id: String?,
    val userId: String,
    val workspaceId: String,
    title: String?,
    titleSource: AgentChatTitleSource?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val language: Language?,
) {
    var title: String = normalizeTitle(title)
        protected set

    var titleSource: AgentChatTitleSource =
        titleSource ?: if (this.title == DEFAULT_TITLE) AgentChatTitleSource.DEFAULT else AgentChatTitleSource.USER
        protected set

    fun titleFromFirstQuestion(message: String): Boolean {
        if (titleSource != AgentChatTitleSource.DEFAULT) return false
        val candidate = questionTitleOf(message)
        if (candidate.isEmpty()) return false
        title = candidate
        titleSource = AgentChatTitleSource.QUESTION
        return true
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        const val DEFAULT_TITLE = "새 대화"

        const val MAX_NAMED_TITLE_LENGTH = 100

        private val SPACES = Regex("\\s{2,}")

        fun create(userId: String, workspaceId: String, title: String?): AgentChat =
            AgentChat(null, userId, workspaceId, title, null, Instant.EPOCH, Instant.EPOCH, null)

        fun restore(
            id: String,
            userId: String,
            workspaceId: String,
            title: String,
            titleSource: AgentChatTitleSource,
            createdAt: Instant,
            updatedAt: Instant,
            language: Language? = null,
        ): AgentChat = AgentChat(id, userId, workspaceId, title, titleSource, createdAt, updatedAt, language)

        fun questionTitleOf(message: String): String = namedTitleOf(ScopeMarkers.strip(message)).take(MAX_TITLE_LENGTH)

        fun namedTitleOf(value: String): String = singleLine(value).replace(SPACES, " ")

        private fun normalizeTitle(value: String?): String {
            val normalized = value?.let(::singleLine).orEmpty()
            if (normalized.isEmpty()) return DEFAULT_TITLE
            require(normalized.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return normalized
        }
    }
}
