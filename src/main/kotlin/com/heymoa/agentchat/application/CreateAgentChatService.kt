package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CreateAgentChatService(private val createAgentChatHandler: CreateAgentChatHandler) {
    operator fun invoke(userId: String, command: CreateAgentChatCommand): AgentChatResult = try {
        createAgentChatHandler.create(userId, command)
    } catch (e: DataIntegrityViolationException) {
        // 같은 대상 동시 생성 경합: 둘 다 기존 활성을 전환하고 삽입해 partial unique index에 걸린 경우.
        // 재시도하면 먼저 들어간 세션이 전환 대상으로 잡혀 성공한다.
        createAgentChatHandler.create(userId, command)
    }
}
