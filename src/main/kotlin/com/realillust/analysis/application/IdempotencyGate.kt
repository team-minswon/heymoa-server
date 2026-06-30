package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.AnalysisReceiptResult

interface IdempotencyGate {
    fun checkOrClaim(context: AnalysisAdmissionContext, requestHash: String): IdempotencyResult
    fun complete(
        context: AnalysisAdmissionContext,
        requestHash: String,
        analysisId: Long,
        result: AnalysisReceiptResult,
    )
}
