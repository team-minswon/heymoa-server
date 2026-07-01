package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class RateLimitExceededException(message: String = "요청 한도를 초과했습니다.") : BaseException(message)
