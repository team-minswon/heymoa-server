package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.infra.ai.AgentChatSseClient
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.infra.ai.dto.ResumeApprovalApiRequest
import org.springframework.stereotype.Component

/**
 * AI 요청 조립 + SSE 스트림 조율을 캡슐화한다(Service → Handler → Infra 경계).
 * 정상 종료 시 assistant content, error/미완결은 클라이언트가 null/예외로 신호한다.
 *
 * **스코프가 요청마다 실린다.** 예전에는 대화의 성격(`workspace`·`note`)을 한 번 보냈는데,
 * 이제 이 턴에 볼 회의록·프로젝트 목록을 나른다 — 같은 대화에서 매 질문의 범위가 다를 수 있다.
 */
@Component
class DispatchAgentChatHandler(private val agentChatSseClient: AgentChatSseClient) {
    fun stream(
        chatId: String,
        turnId: String,
        workspaceId: String,
        scope: List<ScopeRef>,
        requestedBy: String,
        message: String,
        toolCredentials: Map<String, String>,
        onLine: () -> Unit = {},
        onEvent: (String, String) -> Unit,
    ): String? {
        val request = AgentChatMessageApiRequest(
            message = message,
            workspaceId = workspaceId,
            noteIds = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id },
            projectIds = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id },
            requestedBy = requestedBy,
            turnId = turnId,
            toolCredentials = toolCredentials,
        )
        return agentChatSseClient.stream(chatId, request, onLine, onEvent)
    }

    /**
     * 승인을 확정하고 **답의 나머지 절반을 같은 모양의 SSE 로** 받는다.
     *
     * **메시지 요청이 받는 것을 전부 다시 받는다** — ai 가 1차에서 붙들어 둔 것이 하나도
     * 없으므로 범위도 크리덴셜도 이 요청이 다시 실어 와야 한다 (APP-482).
     *
     * **토큰을 여기서 받는다** — 턴을 열 때 꺼낸 것을 들고 있으면 대기가 길어질수록 만료에
     * 걸리는데 **승인 대기에는 상한이 없다.**
     */
    fun resume(
        chatId: String,
        turnId: String,
        approvalId: String,
        decision: String,
        workspaceId: String,
        scope: List<ScopeRef>,
        requestedBy: String,
        message: String,
        toolCredentials: Map<String, String>,
        onLine: () -> Unit = {},
        onEvent: (String, String) -> Unit,
    ): String? = agentChatSseClient.resume(
        chatId,
        approvalId,
        ResumeApprovalApiRequest(
            decision = decision,
            message = message,
            workspaceId = workspaceId,
            noteIds = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id },
            projectIds = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id },
            requestedBy = requestedBy,
            turnId = turnId,
            toolCredentials = toolCredentials,
        ),
        onLine,
        onEvent,
    )
}
