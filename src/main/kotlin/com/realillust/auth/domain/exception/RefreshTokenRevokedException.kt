package com.realillust.auth.domain.exception

class RefreshTokenRevokedException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
