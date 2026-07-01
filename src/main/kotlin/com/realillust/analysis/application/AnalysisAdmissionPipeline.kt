package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.UsageReservationGrant
import org.springframework.stereotype.Service

@Service
class AnalysisAdmissionPipeline(private val quotaGate: QuotaGate) {
    fun admit(context: AnalysisAdmissionContext): UsageReservationGrant = quotaGate.reserve(context)
}
