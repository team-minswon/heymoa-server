package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * **동시 생성이 대화를 여러 개 만드는 것이 정답이다.** 예전에는 「워크스페이스당 활성 대화
 * 하나」를 지키는 부분 유니크 인덱스 때문에 3회 재시도 루프가 있었는데, 그 인덱스가 사라지면서
 * 경합 자체가 없어졌다 (APP-488).
 */
@Service
class CreateAgentChatService(private val createAgentChatHandler: CreateAgentChatHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, workspaceId: String, command: CreateAgentChatCommand): AgentChatResult {
        val chat = createAgentChatHandler.create(userId, workspaceId, command)
        log.info("에이전트 챗 생성: userId={}, workspaceId={}, chatId={}", userId, workspaceId, chat.chatId)
        return chat
    }
}
