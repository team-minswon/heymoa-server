package com.realillust.auth.application.exception

class RefreshTokenExpiredException(message: String = "리프레시 토큰이 만료되었습니다.", cause: Throwable? = null) :
    AuthException(message, cause)
