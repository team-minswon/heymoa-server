package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext

interface IdempotencyGate {
    fun check(context: AnalysisAdmissionContext)
}
