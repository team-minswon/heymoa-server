package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class AnalysisNotFoundException(message: String = "분석을 찾을 수 없습니다.") : BaseException(message)
