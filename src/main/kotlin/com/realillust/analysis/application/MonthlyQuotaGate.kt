package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.UsageReservationGrant
import org.springframework.stereotype.Component

@Component
class MonthlyQuotaGate(private val analysisUsageHandler: AnalysisUsageHandler) : QuotaGate {
    override fun reserve(context: AnalysisAdmissionContext): UsageReservationGrant =
        analysisUsageHandler.reserveCapacity(context.organizationId)
}
