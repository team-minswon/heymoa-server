package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisAdmissionContext

interface AnalysisRateLimiter {
    fun check(context: AnalysisAdmissionContext)
}
