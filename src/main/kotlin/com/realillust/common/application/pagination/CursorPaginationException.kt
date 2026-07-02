package com.realillust.common.application.pagination

import com.realillust.common.domain.BaseException

class InvalidCursorLimitException(message: String = "조회 limit이 올바르지 않습니다.") : BaseException(message)

class InvalidCursorException(message: String = "조회 cursor가 올바르지 않습니다.") : BaseException(message)
