package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopQuotaGate : QuotaGate {
    override fun reserve(context: AnalysisAdmissionContext) = Unit
}
