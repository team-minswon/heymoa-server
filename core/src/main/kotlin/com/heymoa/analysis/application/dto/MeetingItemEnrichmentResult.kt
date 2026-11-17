package com.heymoa.analysis.application.dto

import java.time.LocalDate

data class MeetingItemEnrichmentResult(val assignments: List<Assignment>) : MeetingAnalysisResult {
    override val references: Set<MeetingAnalysisReference>
        get() = assignments.map { it.proposal }.toSet()

    override val citations: Set<String>
        get() = assignments.flatMap { it.citations }.toSet()

    val assignees: Set<MeetingAssigneeReference>
        get() = assignments.mapNotNull { it.assignee }.toSet()

    data class Assignment(
        val proposal: MeetingAnalysisReference,
        val assignee: MeetingAssigneeReference?,
        val due: LocalDate?,
        val citations: List<String>,
    )
}
