package com.realillust.user.application.exception

import com.realillust.common.domain.BaseException

class UserNotFoundException(message: String = "사용자를 찾을 수 없습니다.", cause: Throwable? = null) :
    BaseException(message, cause)
