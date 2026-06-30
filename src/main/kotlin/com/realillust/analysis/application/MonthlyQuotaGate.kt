package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import org.springframework.stereotype.Service

@Service
class MonthlyQuotaGate(private val analysisUsageService: AnalysisUsageService) : QuotaGate {
    override fun reserve(context: AnalysisAdmissionContext) {
        analysisUsageService.assertCapacity(context.organizationId)
    }
}
