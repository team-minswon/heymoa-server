package com.realillust.auth.domain.exception

class InvalidGoogleTokenException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
