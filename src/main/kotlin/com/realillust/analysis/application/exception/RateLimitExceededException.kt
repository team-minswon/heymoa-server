package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class RateLimitExceededException(message: String = "Rate limit exceeded.") : BaseException(message)
