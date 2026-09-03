package com.heymoa.agentchat.presentation.api.dto

/** `202` 의 본문. 이 값으로 스트림을 열고 중지를 누른다. */
data class AgentChatTurnStartedResponse(val turnId: String)
