package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import org.springframework.stereotype.Service

@Service
class AnalysisAdmissionPipeline(
    private val rateLimitGate: RateLimitGate,
    private val quotaGate: QuotaGate,
) {
    fun admit(context: AnalysisAdmissionContext) {
        rateLimitGate.check(context)
        quotaGate.reserve(context)
    }
}
