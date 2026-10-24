package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.LogContext
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * AI 제목 요청의 「의도 기록」이다(APP-1431). 정산이 턴을 `COMPLETED` 로 굳힌 같은 트랜잭션에서 부른다 — 표식(`title_ai_requested_at`)과
 * 아웃박스 행이 함께 남거나 함께 사라진다. ai 호출은 큐 소비자([ApplyAiAgentChatTitleService])가 트랜잭션 밖에서 한다.
 *
 * 대화당 한 번이다. 표식의 조건부 UPDATE 가 「아직 안 찍었고 자동 제목」일 때만 통과하므로 두 번째 완료 턴과 사용자가 이미 이름을
 * 바꾼 대화는 여기서 끝난다. 첫 턴이 실패·취소였으면 다음 정상 턴이 처음 정상 완료된 턴이다.
 *
 * 범위 칩만 있는 질문은 요청하지 않고 표식도 안 찍는다 — 다음 정상 턴의 질문으로 짓는다.
 */
@Component
class RequestAgentChatTitleHandler(
    private val agentChatRepository: AgentChatRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val outbox: OutboxEventRepository,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun requestOnce(chatId: String, turnId: String, workspaceId: String?, now: Instant) {
        val question = messageRepository.findUserMessageByTurnId(turnId)?.content ?: return
        if (AgentChat.questionTitleOf(question).isEmpty()) return
        if (!agentChatRepository.markTitleAiRequested(chatId, now)) return
        outbox.save(
            OutboxEvent.of(
                eventType = AgentChatOutboxEvent.TITLE_REQUESTED.name,
                aggregateId = chatId,
                payload = buildMap {
                    put("turnId", turnId)
                    workspaceId?.let { put(LogContext.WORKSPACE_ID, it) }
                },
                now = now,
            ),
        )
    }
}
