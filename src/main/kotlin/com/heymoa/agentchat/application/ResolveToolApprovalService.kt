package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatUpstreamRejectedException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 승인 카드에 답한다 — 게이트 넷 + claim → ai 에 재개 `202` — 하고 턴 id 를 돌려준다.
 *
 * **ai 가 못 받으면 claim 을 되돌린다.** 여기서 턴을 실패로 굳히면 답을 절반 받은 턴이 죽는다.
 * 카드는 살아 있고 사용자는 잠시 뒤 다시 누른다.
 */
@Service
class ResolveToolApprovalService(
    private val toolApprovalResolutionHandler: ToolApprovalResolutionHandler,
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val userNameHandler: UserNameHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, chatId: String, approvalId: String, decision: String): String {
        val claimed = toolApprovalResolutionHandler.validateAndClaim(userId, chatId, approvalId)
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        try {
            // 토큰을 여기서 꺼낸다 — 승인 대기에는 상한이 없어 턴을 열 때 꺼낸 것은 죽어 있을 수 있다.
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            val requestedBy = userNameHandler.requireName(userId)
            dispatchAgentChatHandler.resume(
                chatId,
                claimed.turnId,
                approvalId,
                decision,
                chat.workspaceId,
                claimed.scope,
                userId,
                requestedBy,
                claimed.message,
                credentials.credentials,
            )
        } catch (e: AgentChatUpstreamRejectedException) {
            toolApprovalResolutionHandler.releaseClaim(approvalId, claimed.turnId)
            throw ApprovalNotFoundException("heymoa-ai 가 멈춰 선 자리가 이 승인이 아닙니다: $approvalId", e)
        } catch (e: Exception) {
            toolApprovalResolutionHandler.releaseClaim(approvalId, claimed.turnId)
            log.warn(
                "승인 재개를 넘기지 못해 claim 을 되돌립니다: chatId={}, approvalId={}, reason={}",
                chatId,
                approvalId,
                e.javaClass.simpleName,
            )
            throw e
        }
        return claimed.turnId
    }
}
