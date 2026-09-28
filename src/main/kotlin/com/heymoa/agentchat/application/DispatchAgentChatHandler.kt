package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.infra.ai.AgentChatAiClient
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.infra.ai.dto.ResumeApprovalApiRequest
import com.heymoa.user.application.UserNameHandler
import org.springframework.stereotype.Component

/**
 * ai 에 턴 시작·승인 재개를 넘긴다. 범위는 요청마다 실린다 — 같은 대화에서 질문마다 범위가 다를 수 있다.
 *
 * 크리덴셜은 부를 때마다 새로 꺼낸다. 승인 대기에는 상한이 없어 턴을 열 때 꺼낸 토큰은 재개 때 죽어 있을 수 있다.
 */
@Component
class DispatchAgentChatHandler(
    private val agentChatAiClient: AgentChatAiClient,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val userNameHandler: UserNameHandler,
) {
    fun start(
        chatId: String,
        workspaceId: String,
        turnId: String,
        userId: String,
        question: String,
        scope: List<ScopeRef>,
    ) {
        val credentials = toolCredentialsHandler.buildForWorkspace(workspaceId).credentials
        agentChatAiClient.start(
            chatId,
            AgentChatMessageApiRequest(
                message = question,
                workspaceId = workspaceId,
                noteIds = scope.idsOf(ScopeRefKind.NOTE),
                projectIds = scope.idsOf(ScopeRefKind.PROJECT),
                requestedBy = userNameHandler.requireName(userId),
                requestedByUserId = userId,
                turnId = turnId,
                toolCredentials = credentials,
            ),
        )
    }

    /** ai 가 1차에서 붙들어 둔 것이 없어서, 메시지 요청이 싣는 것을 전부 다시 싣는다. */
    fun resume(chatId: String, approvalId: String, decision: String, userId: String, claimed: ClaimedApproval) {
        val credentials = toolCredentialsHandler.buildForWorkspace(claimed.workspaceId).credentials
        agentChatAiClient.resume(
            chatId,
            approvalId,
            ResumeApprovalApiRequest(
                decision = decision,
                message = claimed.message,
                workspaceId = claimed.workspaceId,
                noteIds = claimed.scope.idsOf(ScopeRefKind.NOTE),
                projectIds = claimed.scope.idsOf(ScopeRefKind.PROJECT),
                requestedBy = userNameHandler.requireName(userId),
                requestedByUserId = userId,
                turnId = claimed.turnId,
                toolCredentials = credentials,
            ),
        )
    }

    private fun List<ScopeRef>.idsOf(kind: ScopeRefKind) = filter { it.kind == kind }.map { it.id }
}
