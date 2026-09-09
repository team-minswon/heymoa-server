package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.domain.MeetingEvaluationAxis
import com.heymoa.analysis.domain.MeetingEvaluationResult

data class MeetingEvaluationResultRequest(
    val observations: List<Observation>,
    val scope: String,
    val criteria: String,
    @param:JsonProperty(required = true) val unavailableReason: String?,
) {
    fun toResult() = MeetingEvaluationResult(
        observations.map {
            it.toObservation()
        },
        scope,
        criteria,
        unavailableReason,
    )

    data class Observation(
        val axis: MeetingEvaluationAxis,
        val observation: String,
        val suggestion: String,
        val proposals: List<MeetingAnalysisReferenceRequest>,
        val citations: List<String>,
    ) {
        fun toObservation() = MeetingEvaluationResult.Observation(
            axis,
            observation,
            suggestion,
            proposals.map { it.toReference() },
            citations,
        )
    }
}
