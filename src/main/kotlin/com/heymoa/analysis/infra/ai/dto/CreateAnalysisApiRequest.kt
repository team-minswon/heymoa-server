package com.heymoa.analysis.infra.ai.dto

data class CreateAnalysisApiRequest(
    val analysisId: String,
    val noteId: String,
    val callbackUrl: String,
    val segments: List<SegmentPayload>,
)

data class SegmentPayload(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class AnalysisAcceptedApiResponse(
    val analysisId: String,
    val status: String,
)
