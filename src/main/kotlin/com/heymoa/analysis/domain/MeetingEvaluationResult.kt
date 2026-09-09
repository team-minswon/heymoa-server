package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.common.domain.reject

enum class MeetingEvaluationAxis { DECISION_CLARITY, ACTION_SPECIFICITY, REMAINING_QUESTIONS }

data class MeetingEvaluationResult(
    val observations: List<Observation>,
    val scope: String,
    val criteria: String,
    val unavailableReason: String?,
) : MeetingAnalysisResult {
    init {
        reject(
            "범위 공백" to scope.isBlank(),
            "기준 공백" to criteria.isBlank(),
            "평가 불가 이유 공백" to (unavailableReason?.isBlank() == true),
            "관찰 없음과 평가 불가 이유가 어긋남" to (observations.isEmpty() != (unavailableReason != null)),
        ) { MeetingAnalysisResultInvalidException(it) }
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
            reject(
                "관찰 공백" to observation.isBlank(),
                "제안 공백" to suggestion.isBlank(),
                "근거 없는 관찰" to (proposals.isEmpty() && citations.isEmpty()),
                *citationRules(citations).toTypedArray(),
            ) { MeetingAnalysisResultInvalidException(it) }
        }
    }
}
