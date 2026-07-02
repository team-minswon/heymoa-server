package com.realillust.analysis.presentation.api.dto

import com.realillust.analysis.application.dto.AnalysisListItemResult
import java.time.Instant

data class AnalysisListItemResponse(
    val analysisId: String,
    val status: String,
    val source: String,
    val apiKeyId: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun from(result: AnalysisListItemResult): AnalysisListItemResponse = AnalysisListItemResponse(
            analysisId = result.analysisId.toString(),
            status = result.status.name,
            source = result.source.name,
            apiKeyId = result.apiKeyId,
            createdAt = result.createdAt,
            updatedAt = result.updatedAt,
        )
    }
}
