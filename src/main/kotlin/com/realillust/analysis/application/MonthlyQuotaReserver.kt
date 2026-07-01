package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.UsageReservationGrant
import org.springframework.stereotype.Component

@Component
class MonthlyQuotaReserver(private val analysisUsageHandler: AnalysisUsageHandler) : QuotaReserver {
    override fun reserve(context: AnalysisAdmissionContext): UsageReservationGrant =
        analysisUsageHandler.reserveCapacity(context.organizationId)
}
