package com.realillust.analysis.presentation.dto

import com.realillust.analysis.application.dto.AnalysisReceiptResult

data class AnalysisReceiptResponse(val analysisId: String, val status: String)

fun AnalysisReceiptResult.toResponse(): AnalysisReceiptResponse = AnalysisReceiptResponse(
    analysisId = analysisId,
    status = status,
)
