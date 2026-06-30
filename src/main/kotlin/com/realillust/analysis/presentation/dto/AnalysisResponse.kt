package com.realillust.analysis.presentation.dto

import com.realillust.analysis.application.dto.AnalysisResult

data class AnalysisResponse(val analysisId: String, val status: String)

fun AnalysisResult.toResponse(): AnalysisResponse = AnalysisResponse(
    analysisId = analysisId,
    status = status,
)
