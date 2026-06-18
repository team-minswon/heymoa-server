package com.realillust.auth.domain.exception

class RefreshTokenReusedException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
