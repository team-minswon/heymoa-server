package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisAdmissionContext
import com.heymoa.analysis.application.dto.UsageReservationGrant
import org.springframework.stereotype.Component

@Component
class MonthlyQuotaReserver(private val analysisUsageHandler: AnalysisUsageHandler) : QuotaReserver {
    override fun reserve(context: AnalysisAdmissionContext): UsageReservationGrant =
        analysisUsageHandler.reserveCapacity(context.organizationId)
}
