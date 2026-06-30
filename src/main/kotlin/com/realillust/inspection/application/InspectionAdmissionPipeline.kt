package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Service

@Service
class InspectionAdmissionPipeline(
    private val idempotencyGate: IdempotencyGate,
    private val rateLimitGate: RateLimitGate,
    private val quotaGate: QuotaGate,
) {
    fun admit(context: InspectionAdmissionContext) {
        idempotencyGate.check(context)
        rateLimitGate.check(context)
        quotaGate.reserve(context)
    }
}
