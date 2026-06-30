package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class AnalysisNotFoundException(message: String = "Analysis not found.") : BaseException(message)
