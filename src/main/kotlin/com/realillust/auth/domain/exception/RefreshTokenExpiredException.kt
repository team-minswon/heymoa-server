package com.realillust.auth.domain.exception

class RefreshTokenExpiredException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
