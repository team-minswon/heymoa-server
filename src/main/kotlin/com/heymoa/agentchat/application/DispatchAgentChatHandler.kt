package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.infra.ai.AgentChatAiClient
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.infra.ai.dto.ResumeApprovalApiRequest
import org.springframework.stereotype.Component

/**
 * ai 요청 조립 (Service → Handler → Infra 경계). 범위는 **요청마다** 실린다 — 같은 대화에서 매 질문의
 * 범위가 다를 수 있다.
 */
@Component
class DispatchAgentChatHandler(private val agentChatAiClient: AgentChatAiClient) {
    fun start(
        chatId: String,
        turnId: String,
        workspaceId: String,
        scope: List<ScopeRef>,
        requestedByUserId: String,
        requestedBy: String,
        message: String,
        toolCredentials: Map<String, String>,
    ) = agentChatAiClient.start(
        chatId,
        AgentChatMessageApiRequest(
            message = message,
            workspaceId = workspaceId,
            noteIds = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id },
            projectIds = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id },
            requestedBy = requestedBy,
            requestedByUserId = requestedByUserId,
            turnId = turnId,
            toolCredentials = toolCredentials,
        ),
    )

    /**
     * **메시지 요청이 받는 것을 전부 다시 받는다** — ai 가 1차에서 붙들어 둔 것이 하나도 없다 (APP-482).
     * 토큰은 승인 시점에 다시 꺼낸 것이다 — 턴을 열 때 꺼낸 것은 이미 죽어 있을 수 있다.
     */
    fun resume(
        chatId: String,
        turnId: String,
        approvalId: String,
        decision: String,
        workspaceId: String,
        scope: List<ScopeRef>,
        requestedByUserId: String,
        requestedBy: String,
        message: String,
        toolCredentials: Map<String, String>,
    ) = agentChatAiClient.resume(
        chatId,
        approvalId,
        ResumeApprovalApiRequest(
            decision = decision,
            message = message,
            workspaceId = workspaceId,
            noteIds = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id },
            projectIds = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id },
            requestedBy = requestedBy,
            requestedByUserId = requestedByUserId,
            turnId = turnId,
            toolCredentials = toolCredentials,
        ),
    )
}
