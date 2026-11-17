package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.shared.domain.Language
import java.time.Instant

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findById(id: String): AgentChat?

    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    fun initializeLanguage(chatId: String, language: Language)

    fun lockForKeyShare(id: String): Boolean

    fun lockForDeletion(target: AgentChatDeletionTarget): List<AgentChat>

    fun deleteAll(ids: Collection<String>)

    fun touch(chatId: String, now: Instant)

    fun replaceTitle(
        chatId: String,
        title: String,
        source: AgentChatTitleSource,
        onlyIfSourceIn: Collection<AgentChatTitleSource>,
    ): Boolean

    fun rename(chatId: String, userId: String, title: String): Boolean

    fun markTitleAiRequested(chatId: String, now: Instant): Boolean
}
