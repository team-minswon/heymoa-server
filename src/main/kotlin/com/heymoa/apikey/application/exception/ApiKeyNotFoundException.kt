package com.heymoa.apikey.application.exception

import com.heymoa.common.domain.BaseException

class ApiKeyNotFoundException(message: String = "API 키를 찾을 수 없습니다.") : BaseException(message)
