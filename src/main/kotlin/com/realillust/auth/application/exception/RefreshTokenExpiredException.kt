package com.realillust.auth.application.exception

class RefreshTokenExpiredException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
