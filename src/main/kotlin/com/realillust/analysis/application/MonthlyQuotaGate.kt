package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.UsageReservationGrant
import org.springframework.stereotype.Service

@Service
class MonthlyQuotaGate(private val analysisUsageService: AnalysisUsageService) : QuotaGate {
    override fun reserve(context: AnalysisAdmissionContext): UsageReservationGrant =
        analysisUsageService.reserveCapacity(context.organizationId)
}
