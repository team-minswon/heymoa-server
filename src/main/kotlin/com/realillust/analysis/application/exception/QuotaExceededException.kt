package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class QuotaExceededException(message: String = "사용량 한도를 초과했습니다.") : BaseException(message)
