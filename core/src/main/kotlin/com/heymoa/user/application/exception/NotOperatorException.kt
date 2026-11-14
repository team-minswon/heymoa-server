package com.heymoa.user.application.exception

import com.heymoa.shared.domain.BaseException

/** 운영자 전용 기능을 운영자가 아닌 사용자가 불렀다(APP-1615). 없는 경로와 같은 404 로 나가 입구를 드러내지 않는다. */
class NotOperatorException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
