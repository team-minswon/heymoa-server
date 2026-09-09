package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 질문 하나를 접수한다 — 검증 · 턴 행 · ai 에 `202` — 하고 턴 id 를 돌려준다.
 *
 * **ai 호출이 실패해도 던지지 않는다.** 턴 행은 이미 서 있으므로 실패로 굳혀야 화면이 스피너에서
 * 빠져나온다. 정산이 `turn_failed` 를 쓰고, 브라우저는 그것을 스트림의 첫 프레임으로 받는다.
 */
@Service
class SendAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val scopeAccessHandler: ScopeAccessHandler,
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val userNameHandler: UserNameHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(
        userId: String,
        chatId: String,
        message: String,
        noteIds: List<String>,
        projectIds: List<String>,
    ): String {
        // 소유권(404) · 범위 경계(400) · 도는 턴(409) 순서다. 턴 행이 서기 전에 끝난다.
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val scope = scopeAccessHandler.resolveWithin(chat.workspaceId, noteIds, projectIds)
        val turnId = startAgentChatTurnHandler.start(userId, chatId, message, scope).turnId
        try {
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            val requestedBy = userNameHandler.requireName(userId)
            dispatchAgentChatHandler.start(
                chatId,
                turnId,
                chat.workspaceId,
                scope,
                userId,
                requestedBy,
                message,
                credentials.credentials,
            )
        } catch (e: Exception) {
            val code = (e as? AgentChatStreamException)?.failureCode ?: TurnFailureCode.INTERNAL_ERROR
            log.warn(
                "agent 채팅 턴을 시작하지 못해 실패로 굳힙니다: chatId={}, turnId={}, code={}, reason={}",
                chatId,
                turnId,
                code,
                e.javaClass.simpleName,
            )
            settleAgentChatTurnHandler.settle(chatId, turnId, Forced.Failed(code))
        }
        return turnId
    }
}
