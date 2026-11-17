package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.application.dto.ResumeApprovalApiRequest

/** 돌려주는 것은 ai 가 준 heartbeat 토큰(없으면 null)입니다. */
interface AgentChatAiPort {
    fun start(chatId: String, request: AgentChatMessageApiRequest): String?

    fun resume(chatId: String, approvalId: String, request: ResumeApprovalApiRequest): String?
}
