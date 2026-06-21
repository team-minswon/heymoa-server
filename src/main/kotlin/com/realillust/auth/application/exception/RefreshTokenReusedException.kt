package com.realillust.auth.application.exception

class RefreshTokenReusedException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
