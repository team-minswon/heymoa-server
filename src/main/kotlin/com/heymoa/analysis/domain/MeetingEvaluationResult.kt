package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

enum class MeetingEvaluationAxis { DECISION_CLARITY, ACTION_SPECIFICITY, REMAINING_QUESTIONS }

data class MeetingEvaluationResult(
    val observations: List<Observation>,
    val scope: String,
    val criteria: String,
    val unavailableReason: String?,
) : MeetingAnalysisResult {
    init {
        if (scope.isBlank() || criteria.isBlank() || unavailableReason?.isBlank() == true ||
            observations.isEmpty() != (unavailableReason != null)
        ) {
            throw MeetingAnalysisResultInvalidException()
        }
    }
    override val references get() = observations.flatMap { it.proposals }.toSet()
    override val citations get() = observations.flatMap { it.citations }.toSet()

    data class Observation(
        val axis: MeetingEvaluationAxis,
        val observation: String,
        val suggestion: String,
        val proposals: List<MeetingAnalysisReference>,
        val citations: List<String>,
    ) {
        init {
            if (observation.isBlank() || suggestion.isBlank() || (proposals.isEmpty() && citations.isEmpty()) ||
                citations.distinct().size != citations.size || citations.any { !TSID.isValid(it) }
            ) {
                throw MeetingAnalysisResultInvalidException()
            }
        }
    }
}
