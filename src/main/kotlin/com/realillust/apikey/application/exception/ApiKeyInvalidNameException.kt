package com.realillust.apikey.application.exception

import com.realillust.common.domain.BaseException

class ApiKeyInvalidNameException(message: String = "API 키 이름이 올바르지 않습니다.") : BaseException(message)
