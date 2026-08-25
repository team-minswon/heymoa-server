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
     * 같은 유저·워크스페이스 동시 생성 경합: 여럿이 기존 활성을 전환하고 삽입해 partial unique index에 걸린다.
     * 재시도하면 먼저 들어간 세션이 전환 대상으로 잡혀 수렴한다 — 3개 이상 동시 요청이 재시도끼리
     * 재충돌하는 경우까지 흡수하도록 제한적 반복 재시도한다.
     */
    operator fun invoke(userId: String, workspaceId: String, command: CreateAgentChatCommand): AgentChatResult {
        var lastFailure: DataIntegrityViolationException? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            try {
                val chat = createAgentChatHandler.create(userId, workspaceId, command)
                log.info(
                    "에이전트 챗 생성: userId={}, workspaceId={}, chatId={}, attempt={}",
                    userId,
                    workspaceId,
                    chat.chatId,
                    attempt + 1,
                )
                return chat
            } catch (e: DataIntegrityViolationException) {
                // 되돌릴 수 있는 이상이라 WARN이다. 동시 생성 경합은 재시도로 수렴한다.
                // 마지막 시도에 "재시도"라고 쓰면 읽는 사람이 없는 4번째 시도를 찾는다.
                val retrying = attempt + 1 < MAX_ATTEMPTS
                log.warn(
                    "에이전트 챗 생성 경합 — {}: userId={}, workspaceId={}, attempt={}/{}",
                    if (retrying) "재시도" else "재시도 소진",
                    userId,
                    workspaceId,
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
