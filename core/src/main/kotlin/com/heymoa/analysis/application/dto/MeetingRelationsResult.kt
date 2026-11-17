package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

data class MeetingRelationsResult(
    val contexts: List<Context>,
    val relations: List<Relation>,
    val assignments: List<Assignment> = emptyList(),
    val projectRelations: List<ProjectRelation> = emptyList(),
    val taskChanges: List<TaskChange> = emptyList(),
    val meetingLinks: List<MeetingLink> = emptyList(),
    val agendaLinks: List<AgendaLink> = emptyList(),
    val conflicts: List<MeetingLink> = emptyList(),
) : MeetingAnalysisResult {
    override val references get() = (
        contexts.map { it.proposal } + relations.flatMap { listOf(it.source, it.target) } +
            assignments.map { it.proposal } + projectRelations.map { it.source } + taskChanges.map { it.proposal } +
            (meetingLinks + conflicts).map { it.source }
        ).toSet()
    override val citations get() = (
        contexts.flatMap { it.citations } + relations.flatMap { it.citations } + assignments.flatMap { it.citations } +
            projectRelations.flatMap { it.citations } + taskChanges.flatMap { it.citations }
        ).toSet()

    val assignees: Set<MeetingAssigneeReference>
        get() = (
            assignments.flatMap { listOfNotNull(it.assignee) + it.assigneeCandidates } +
                taskChanges.mapNotNull { it.assignee?.value }
            ).toSet()

    val relationKeys: Set<MeetingRelationKey>
        get() = relations.map { MeetingRelationKey(it.source, it.target, it.kind) }.toSet()

    data class Context(
        val proposal: MeetingAnalysisReference,
        val explanation: String,
        val citations: List<String>,
        val judgment: MeetingRelationJudgment,
    )

    data class Relation(
        val source: MeetingAnalysisReference,
        val target: MeetingAnalysisReference,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val reason: String,
        val judgment: MeetingRelationJudgment,
        val citations: List<String>,
    )

    data class Assignment(
        val proposal: MeetingAnalysisReference,
        val assignee: MeetingAssigneeReference?,
        val assigneeCandidates: List<MeetingAssigneeReference>,
        val due: LocalDate?,
        val dueCandidates: List<LocalDate>,
        val citations: List<String>,
    )

    data class MeetingLink(
        val source: MeetingAnalysisReference,
        val targetNoteId: String?,
        val target: MeetingAnalysisReference?,
        val kind: String,
        val evidenceSequences: List<Long>,
        val reason: String,
        val approvedTarget: KnowledgeReference? = null,
    )

    data class AgendaLink(
        val sourceAgendaId: String?,
        val sourceRef: String?,
        val targetNoteId: String,
        val targetAgendaId: String?,
        val targetRef: String? = null,
    )

    data class ProjectRelation(
        val source: MeetingAnalysisReference,
        val target: KnowledgeReference,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val judgment: MeetingRelationJudgment,
        val endsTarget: Boolean,
        val reason: String,
        val conditions: String?,
        val citations: List<String>,
    )

    data class TaskChange(
        val proposal: MeetingAnalysisReference,
        val target: KnowledgeReference,
        val status: KnowledgeTaskStatus?,
        val assignee: Value<MeetingAssigneeReference?>?,
        val due: Value<LocalDate?>?,
        val reason: String,
        val citations: List<String>,
    )

    data class Value<T>(val value: T)
}
