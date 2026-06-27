package com.realillust.auth.application.exception

class RefreshTokenMissingException(message: String = "리프레시 토큰이 없거나 저장된 세션을 찾을 수 없습니다.", cause: Throwable? = null) :
    AuthException(message, cause)
