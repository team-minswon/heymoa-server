package com.heymoa.user.application.exception

import com.heymoa.common.domain.BaseException

class UserNotFoundException(message: String = "사용자를 찾을 수 없습니다.", cause: Throwable? = null) :
    BaseException(message, cause)
