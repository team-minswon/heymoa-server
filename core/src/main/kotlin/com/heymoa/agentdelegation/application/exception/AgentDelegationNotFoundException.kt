package com.heymoa.agentdelegation.application.exception

import com.heymoa.shared.domain.BaseException

class AgentDelegationNotFoundException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
