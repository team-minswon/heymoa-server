package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class ScopeOutOfWorkspaceException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
