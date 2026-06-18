package com.realillust.auth.domain.exception

class RefreshTokenMissingException(
    message: String? = null,
    cause: Throwable? = null,
) : AuthException(message, cause)
