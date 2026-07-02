package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class AnalysisListInvalidFilterException(message: String = "분석 목록 필터가 올바르지 않습니다.") : BaseException(message)
