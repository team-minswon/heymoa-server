package com.heymoa.apikey.application.exception

import com.heymoa.common.domain.BaseException

class ApiKeyAuthenticationException(message: String = "API 키 인증에 실패했습니다.") : BaseException(message)
