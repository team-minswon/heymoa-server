package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext

interface RateLimitGate {
    fun check(context: AnalysisAdmissionContext)
}
