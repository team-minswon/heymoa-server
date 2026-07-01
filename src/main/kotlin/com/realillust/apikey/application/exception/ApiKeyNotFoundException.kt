package com.realillust.apikey.application.exception

import com.realillust.common.domain.BaseException

class ApiKeyNotFoundException(message: String = "API 키를 찾을 수 없습니다.") : BaseException(message)
