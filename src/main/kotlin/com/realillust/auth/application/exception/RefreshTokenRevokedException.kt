package com.realillust.auth.application.exception

class RefreshTokenRevokedException(message: String = "이미 폐기된 리프레시 토큰입니다.", cause: Throwable? = null) :
    AuthException(message, cause)
