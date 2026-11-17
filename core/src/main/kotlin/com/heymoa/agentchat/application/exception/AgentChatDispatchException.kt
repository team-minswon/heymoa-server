package com.heymoa.agentchat.application.exception

import com.heymoa.agentchat.domain.TurnFailureCode

class AgentChatDispatchException(
    message: String? = null,
    cause: Throwable? = null,
    val failureCode: TurnFailureCode = TurnFailureCode.UPSTREAM_ERROR,
) : RuntimeException(message, cause)
