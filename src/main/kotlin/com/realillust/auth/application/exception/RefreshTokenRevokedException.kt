package com.realillust.auth.application.exception

class RefreshTokenRevokedException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
