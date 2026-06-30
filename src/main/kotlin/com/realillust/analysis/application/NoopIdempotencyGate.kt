package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopIdempotencyGate : IdempotencyGate {
    override fun check(context: AnalysisAdmissionContext) = Unit
}
