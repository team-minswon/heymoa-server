package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

/**
 * RELATIONS 결과. 회의 안 맥락·관계에 더해 할 일 명제의 담당·기한, 이번 회의 명제 → 프로젝트 노드·할 일 관계, 기존 할 일의 변경
 * 제안을 싣는다.
 */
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
    /** 회의 간 연결은 출발(이번 노트 명제)만 요청 범위 검사를 받습니다. 도착은 앞선 노트라 조회할 때 같은 프로젝트에서 찾습니다. */
    override val references get() = (
        contexts.map { it.proposal } + relations.flatMap { listOf(it.source, it.target) } +
            assignments.map { it.proposal } + projectRelations.map { it.source } + taskChanges.map { it.proposal } +
            (meetingLinks + conflicts).map { it.source }
        ).toSet()
    override val citations get() = (
        contexts.flatMap { it.citations } + relations.flatMap { it.citations } + assignments.flatMap { it.citations } +
            projectRelations.flatMap { it.citations } + taskChanges.flatMap { it.citations }
        ).toSet()

    /** 담당·후보·할 일 변경이 가리키는 담당. 요청의 `speakers`·`participants` 안이어야 한다. */
    val assignees: Set<MeetingAssigneeReference>
        get() = (
            assignments.flatMap { listOfNotNull(it.assignee) + it.assigneeCandidates } +
                taskChanges.mapNotNull { it.assignee?.value }
            ).toSet()

    /** 회의 안 관계의 키. SUMMARY 가 이 키로 관계를 가리킨다. */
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

    /** 값이 없을 때만 후보가 있다. */
    data class Assignment(
        val proposal: MeetingAnalysisReference,
        val assignee: MeetingAssigneeReference?,
        val assigneeCandidates: List<MeetingAssigneeReference>,
        val due: LocalDate?,
        val dueCandidates: List<LocalDate>,
        val citations: List<String>,
    )

    /** 이번 노트 명제와 앞선 노트 명제의 연결(APP-827). 서버는 [kind] 를 해석하지 않습니다. */
    data class MeetingLink(
        val source: MeetingAnalysisReference,
        val targetNoteId: String?,
        val target: MeetingAnalysisReference?,
        val kind: String,
        val evidenceSequences: List<Long>,
        val reason: String,
        val approvedTarget: KnowledgeReference? = null,
    )

    /** 이번 노트 안건이 앞선 노트 안건을 잇습니다. 출발은 [sourceAgendaId] 와 [sourceRef] 중 하나입니다. */
    data class AgendaLink(
        val sourceAgendaId: String?,
        val sourceRef: String?,
        val targetNoteId: String,
        val targetAgendaId: String?,
        val targetRef: String? = null,
    )

    /** 서버는 [kind] 를 해석하지 않는다. [endsTarget] 은 도착 노드를 끝내자는 제안이고 끝낼지는 사람이 확정에서 고른다. */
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

    /** 적지 않은 필드는 미변경이고, [Value] 의 값이 null 이면 해제다. 사람이 할 일 API 로 반영한다. */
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
