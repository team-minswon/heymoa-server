package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.ScopeMarkers
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

@Service
class ApplyAiAgentChatTitleService(
    private val agentChatRepository: AgentChatRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val titlePort: AgentChatTitlePort,
    private val transactionTemplate: TransactionTemplate,
    private val hints: UserEventHints,
    private val productEvents: ProductEvents,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(chatId: String, turnId: String) {
        val chat = transactionTemplate.execute { agentChatRepository.findById(chatId) }
            ?: return skip(chatId, "chat_deleted")
        if (chat.titleSource !in AgentChatTitleSource.REPLACEABLE) return discarded(chat, "renamed")
        val input = transactionTemplate.execute { read(turnId) } ?: return skip(chatId, "no_question")

        val title = titlePort.generate(input.question, input.answer)
            ?.let { AgentChat.namedTitleOf(it).take(AgentChat.MAX_NAMED_TITLE_LENGTH) }
            ?.ifEmpty { null }
        if (title == null) {
            record(chat, OUTCOME_FAILED)
            return skip(chatId, "rejected")
        }

        val applied = requireNotNull(
            transactionTemplate.execute {
                agentChatRepository.replaceTitle(
                    chatId,
                    title,
                    AgentChatTitleSource.AI,
                    AgentChatTitleSource.REPLACEABLE,
                )
                    .also {
                        if (it) hints.publishAfterCommit(UserEventHint.ChatsChanged(chat.userId, chat.workspaceId))
                    }
            },
        )
        if (!applied) return discarded(chat, "renamed_or_deleted")
        record(chat, OUTCOME_APPLIED)
        log.info("에이전트 챗 AI 제목 적용 완료: chatId={}, turnId={}", chatId, turnId)
    }

    private fun read(turnId: String): Input? {
        val question = messageRepository.findUserMessageByTurnId(turnId)?.content
            ?.let { AgentChat.namedTitleOf(ScopeMarkers.strip(it)).take(MAX_QUESTION_LENGTH) }
            ?.ifEmpty { null } ?: return null
        return Input(question, "")
    }

    private fun discarded(chat: AgentChat, reason: String) {
        record(chat, OUTCOME_DISCARDED)
        skip(requireNotNull(chat.id), reason)
    }

    private fun record(chat: AgentChat, outcome: String) = productEvents.record(
        ProductEvent(ProductEventName.CHAT_TITLE_GENERATED, chat.userId, chat.workspaceId, mapOf("outcome" to outcome)),
    )

    private fun skip(chatId: String, reason: String) {
        log.info("에이전트 챗 AI 제목 건너뜀: chatId={}, reason={}", chatId, reason)
    }

    private data class Input(val question: String, val answer: String)

    companion object {
        const val MAX_QUESTION_LENGTH = 1000

        const val OUTCOME_APPLIED = "applied"
        const val OUTCOME_DISCARDED = "discarded"
        const val OUTCOME_FAILED = "failed"
    }
}
