package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CreateAgentChatService(private val createAgentChatHandler: CreateAgentChatHandler) {
    /**
     * 같은 대상 동시 생성 경합: 여럿이 기존 활성을 전환하고 삽입해 partial unique index에 걸린다.
     * 재시도하면 먼저 들어간 세션이 전환 대상으로 잡혀 수렴한다 — 3개 이상 동시 요청이 재시도끼리
     * 재충돌하는 경우까지 흡수하도록 제한적 반복 재시도한다.
     */
    operator fun invoke(userId: String, command: CreateAgentChatCommand): AgentChatResult {
        var lastFailure: DataIntegrityViolationException? = null
        repeat(MAX_ATTEMPTS) {
            try {
                return createAgentChatHandler.create(userId, command)
            } catch (e: DataIntegrityViolationException) {
                lastFailure = e
            }
        }
        throw requireNotNull(lastFailure)
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
    }
}
