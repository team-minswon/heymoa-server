package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class AgentChatNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
