package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingEvaluationAxis
import com.heymoa.analysis.domain.MeetingEvaluationResult
import com.heymoa.common.domain.reject

data class MeetingEvaluationResultRequest(
    val observations: List<Observation>,
    val scope: String,
    val criteria: String,
    @param:JsonProperty(required = true) val unavailableReason: String?,
) {
    init {
        reject(
            MeetingAnalysisRejectReason.SCOPE_BLANK to scope.isBlank(),
            MeetingAnalysisRejectReason.CRITERIA_BLANK to criteria.isBlank(),
            MeetingAnalysisRejectReason.UNAVAILABLE_REASON_BLANK to (unavailableReason?.isBlank() == true),
            MeetingAnalysisRejectReason.OBSERVATIONS_UNAVAILABLE_MISMATCH to
                (observations.isEmpty() != (unavailableReason != null)),
        ) { MeetingAnalysisResultInvalidException(it) }
    }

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
        init {
            reject(
                MeetingAnalysisRejectReason.OBSERVATION_BLANK to observation.isBlank(),
                MeetingAnalysisRejectReason.SUGGESTION_BLANK to suggestion.isBlank(),
                MeetingAnalysisRejectReason.OBSERVATION_WITHOUT_EVIDENCE to
                    (proposals.isEmpty() && citations.isEmpty()),
                *citationRules(citations),
            ) { MeetingAnalysisResultInvalidException(it) }
        }

        fun toObservation() = MeetingEvaluationResult.Observation(
            axis,
            observation,
            suggestion,
            proposals.map {
                it.toReference()
            },
            citations,
        )
    }
}
