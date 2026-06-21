package com.realillust.auth.application.exception

class RefreshTokenMissingException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
