package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.application.dto.ResumeApprovalApiRequest

/** heymoa-ai 에 턴 시작·승인 재개를 넘긴다. 구현은 infra/ai 의 `AgentChatAiClient` 다. 돌려주는 것은 ai 가 준 heartbeat 토큰(없으면 null)이다. */
interface AgentChatAiPort {
    fun start(chatId: String, request: AgentChatMessageApiRequest): String?

    fun resume(chatId: String, approvalId: String, request: ResumeApprovalApiRequest): String?
}
