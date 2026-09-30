package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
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
 *
 * ai 가 「자리 없음」이나 「내려가는 중」이면 한 번 더 보낸다. 앞단이 요청마다 태스크를 고르니 둘째는 다른
 * 태스크로 갈 수 있다. 둘 다 ai 가 턴을 시작하기 전에 낸 답이라 같은 `turnId` 로 다시 보내도 두 벌이 안 된다.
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
        val request = AgentChatMessageApiRequest(
            message = question,
            workspaceId = workspaceId,
            noteIds = scope.idsOf(ScopeRefKind.NOTE),
            projectIds = scope.idsOf(ScopeRefKind.PROJECT),
            requestedBy = userNameHandler.requireName(userId),
            requestedByUserId = userId,
            turnId = turnId,
            toolCredentials = credentials,
        )
        onceMoreIfBusy { agentChatAiClient.start(chatId, request) }
    }

    /** ai 가 1차에서 붙들어 둔 것이 없어서, 메시지 요청이 싣는 것을 전부 다시 싣는다. */
    fun resume(chatId: String, approvalId: String, decision: String, userId: String, claimed: ClaimedApproval) {
        val credentials = toolCredentialsHandler.buildForWorkspace(claimed.workspaceId).credentials
        val request = ResumeApprovalApiRequest(
            decision = decision,
            message = claimed.message,
            workspaceId = claimed.workspaceId,
            noteIds = claimed.scope.idsOf(ScopeRefKind.NOTE),
            projectIds = claimed.scope.idsOf(ScopeRefKind.PROJECT),
            requestedBy = userNameHandler.requireName(userId),
            requestedByUserId = userId,
            turnId = claimed.turnId,
            toolCredentials = credentials,
        )
        onceMoreIfBusy { agentChatAiClient.resume(chatId, approvalId, request) }
    }

    private fun onceMoreIfBusy(call: () -> Unit) = try {
        call()
    } catch (_: AgentChatAiBusyException) {
        call()
    }

    private fun List<ScopeRef>.idsOf(kind: ScopeRefKind) = filter { it.kind == kind }.map { it.id }
}
