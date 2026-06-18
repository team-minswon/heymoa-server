package com.realillust.auth.application.exception

sealed class TokenException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class BlankTokenException(
    cause: Throwable? = null,
) : TokenException("Access token is blank.", cause)

class TokenExpiredException(
    cause: Throwable? = null,
) : TokenException("Access token has expired.", cause)

class InvalidTokenException(
    cause: Throwable? = null,
) : TokenException("Invalid access token.", cause)
