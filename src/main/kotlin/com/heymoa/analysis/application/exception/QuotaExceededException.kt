package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class QuotaExceededException(message: String = "사용량 한도를 초과했습니다.") : BaseException(message)
