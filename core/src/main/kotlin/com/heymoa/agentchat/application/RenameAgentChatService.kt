package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 내 대화의 이름을 바꾼다(APP-1431). 바꾼 뒤로는 첫 질문·AI 제목이 덮지 않는다(`USER`). 남의 대화와 없는 대화는 같은 404 다.
 *
 * 길이·빈 값은 요청 검증이 새 값에만 본다 — 지금 제목이 100자를 넘는 옛 대화도 바꿀 수 있다. 같은 이름이면 아무것도 안 쓰고 알림도
 * 안 낸다. 목록 정렬 시각은 안 민다 — 이름만 바꿨다고 목록 맨 위로 오지 않는다.
 */
@Service
class RenameAgentChatService(private val agentChatRepository: AgentChatRepository, private val hints: UserEventHints) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, chatId: String, title: String): AgentChatResult {
        val chat = agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()
        val normalized = AgentChat.namedTitleOf(title)
        val result = AgentChatResult.from(chat)
        if (normalized == chat.title) return result
        // 읽은 뒤 지워졌으면 0행이다 — 없는 대화와 같은 404
        if (!agentChatRepository.rename(chatId, userId, normalized)) throw AgentChatNotFoundException()
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, chat.workspaceId))
        afterCommit { log.info("에이전트 챗 이름 변경 완료: workspaceId={}, chatId={}", chat.workspaceId, chatId) }
        return result.copy(title = normalized, titleSource = AgentChatTitleSource.USER)
    }
}
