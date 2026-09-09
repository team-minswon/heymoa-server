package com.heymoa.analysis.domain

enum class MeetingEvaluationAxis { DECISION_CLARITY, ACTION_SPECIFICITY, REMAINING_QUESTIONS }

data class MeetingEvaluationResult(
    val observations: List<Observation>,
    val scope: String,
    val criteria: String,
    val unavailableReason: String?,
) : MeetingAnalysisResult {
    override val references get() = observations.flatMap { it.proposals }.toSet()
    override val citations get() = observations.flatMap { it.citations }.toSet()

    data class Observation(
        val axis: MeetingEvaluationAxis,
        val observation: String,
        val suggestion: String,
        val proposals: List<MeetingAnalysisReference>,
        val citations: List<String>,
    )
}
