package com.heymoa.agentcontext.application.exception

import com.heymoa.common.domain.BaseException

class InternalApiUnauthorizedException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
