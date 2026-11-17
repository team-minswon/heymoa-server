package com.heymoa.agentdelegation.application.exception

import com.heymoa.shared.domain.BaseException

class AgentOAuthWriteScopeNotRequestedException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
