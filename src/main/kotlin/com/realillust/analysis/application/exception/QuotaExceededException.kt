package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class QuotaExceededException(message: String = "Quota exceeded.") : BaseException(message)
