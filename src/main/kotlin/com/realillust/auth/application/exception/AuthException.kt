package com.realillust.auth.application.exception

import com.realillust.common.domain.BaseException

sealed class AuthException(
    message: String? = null,
    cause: Throwable? = null,
) : BaseException(message, cause)
