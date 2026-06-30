package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import org.springframework.stereotype.Service

@Service
class AnalysisAdmissionPipeline(
    private val idempotencyGate: IdempotencyGate,
    private val rateLimitGate: RateLimitGate,
    private val quotaGate: QuotaGate,
) {
    fun admit(context: AnalysisAdmissionContext) {
        idempotencyGate.check(context)
        rateLimitGate.check(context)
        quotaGate.reserve(context)
    }
}
