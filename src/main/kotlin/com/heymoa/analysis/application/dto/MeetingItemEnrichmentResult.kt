package com.heymoa.analysis.application.dto

import java.time.LocalDate

/** ITEM_ENRICHMENT 결과. 화자가 있는 요청에서 할 일 명제마다 판정한 담당 · 기한이다. */
data class MeetingItemEnrichmentResult(val assignments: List<Assignment>) : MeetingAnalysisResult {
    override val references: Set<MeetingAnalysisReference>
        get() = assignments.map { it.proposal }.toSet()

    override val citations: Set<String>
        get() = assignments.flatMap { it.citations }.toSet()

    /** 요청의 `speakers` · `participants` 안이어야 한다. */
    val assignees: Set<MeetingAssigneeReference>
        get() = assignments.mapNotNull { it.assignee }.toSet()

    data class Assignment(
        val proposal: MeetingAnalysisReference,
        val assignee: MeetingAssigneeReference?,
        val due: LocalDate?,
        val citations: List<String>,
    )
}
