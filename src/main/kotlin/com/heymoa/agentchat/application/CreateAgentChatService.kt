package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CreateAgentChatService(private val createAgentChatHandler: CreateAgentChatHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 같은 대상 동시 생성 경합: 여럿이 기존 활성을 전환하고 삽입해 partial unique index에 걸린다.
     * 재시도하면 먼저 들어간 세션이 전환 대상으로 잡혀 수렴한다 — 3개 이상 동시 요청이 재시도끼리
     * 재충돌하는 경우까지 흡수하도록 제한적 반복 재시도한다.
     */
    operator fun invoke(userId: String, command: CreateAgentChatCommand): AgentChatResult {
        var lastFailure: DataIntegrityViolationException? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            try {
                val chat = createAgentChatHandler.create(userId, command)
                log.info(
                    "에이전트 챗 생성: userId={}, scope={}, chatId={}, attempt={}",
                    userId,
                    command.scope,
                    chat.chatId,
                    attempt + 1,
                )
                return chat
            } catch (e: DataIntegrityViolationException) {
                // 되돌릴 수 있는 이상이라 WARN이다. 동시 생성 경합은 재시도로 수렴한다.
                log.warn(
                    "에이전트 챗 생성 경합 — 재시도: userId={}, scope={}, attempt={}/{}",
                    userId,
                    command.scope,
                    attempt + 1,
                    MAX_ATTEMPTS,
                )
                lastFailure = e
            }
        }
        throw requireNotNull(lastFailure)
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
    }
}
