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

/**
 * 큐에서 받은 AI 제목 요청 하나를 처리한다(APP-1431). 「의도 기록([RequestAgentChatTitleHandler]) → ai 호출 → 결과 기록」의 뒤 둘이다.
 *
 * - 읽기와 결과 기록은 짧은 트랜잭션이고 ai 호출은 그 밖이다. ai 를 기다리는 동안 커넥션도 행 잠금도 쥐지 않는다.
 * - 결과 기록은 조건부 UPDATE 다(`title_source IN ('DEFAULT','QUESTION')`). ai 를 기다리는 사이 사용자가 이름을 바꿨으면 0행이고 버린다.
 *   대화가 지워졌어도(삭제·나가기·탈퇴) 0행이고 조용히 끝난다 — 오류도 알림도 없다.
 * - ai 가 짓지 못했다고 거절하면(422) 임시 제목 그대로 끝낸다. 닿지 않으면 던져 큐가 재배달하고, 끝내 실패하면 DLQ 로 간다 — 그동안도
 *   임시 제목이라 사용자는 모른다.
 *
 * 결과를 제품 사건 `chat_title_generated` 하나로 남긴다(`outcome` 만, 제목·대화 id 는 안 싣는다). 던져서 재배달되는 시도는 세지 않는다 —
 * 시도마다 세면 한 대화가 여러 번 잡힌다. 대화가 이미 지워져 사람을 모르는 경우도 안 센다.
 *
 * 질문·답변 본문과 제목은 로그에 남기지 않는다.
 */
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

    /** 질문이 없으면 null — ai 를 부르지 않는다. */
    private fun read(turnId: String): Input? {
        val question = messageRepository.findUserMessageByTurnId(turnId)?.content
            ?.let { AgentChat.namedTitleOf(ScopeMarkers.strip(it)).take(MAX_QUESTION_LENGTH) }
            ?.ifEmpty { null } ?: return null
        // 승인 카드·도구로만 끝난 턴은 답변이 없다. 빈 답변으로 보내고 ai 는 질문만으로 짓는다
        val answer = messageRepository.findFirstAssistantMessageByTurnId(turnId)?.content.orEmpty()
            .take(MAX_ANSWER_LENGTH)
        return Input(question, answer)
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
        const val MAX_ANSWER_LENGTH = 1500

        const val OUTCOME_APPLIED = "applied"
        const val OUTCOME_DISCARDED = "discarded"
        const val OUTCOME_FAILED = "failed"
    }
}
