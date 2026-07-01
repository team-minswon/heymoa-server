package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext

interface AnalysisRateLimiter {
    fun check(context: AnalysisAdmissionContext)
}
