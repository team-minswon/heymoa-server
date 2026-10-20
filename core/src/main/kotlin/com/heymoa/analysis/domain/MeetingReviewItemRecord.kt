package com.heymoa.analysis.domain

import com.heymoa.shared.domain.ProposalKind
import java.time.Instant
import java.time.LocalDate

/**
 * 검토본 안의 항목 한 행. 검토 항목([MeetingReviewItem])의 값에, 확정이 붙이는 할 일 연결과 노드 종료 시각을 더한 모양이다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `MeetingReviewItemEntity` 가 한다(APP-983). 변경 감지로 저장되지
 * 않는다 — 검토본 안에서 바꾼 것은 [MeetingReview] 를 `save` 할 때, 노드로서 [end] 한 것은 `ProjectKnowledgeRepository.saveNode` 로
 * 저장한다. 두 저장은 겹치는 열이 없다(검토본 저장은 종료 열을 쓰지 않는다).
 */
class MeetingReviewItemRecord private constructor(
    val itemId: String,
    val kind: ProposalKind,
    val originalProposalRef: ReviewOriginalProposalRef?,
    val authoredByUserId: String?,
    val topicOrdinal: Int?,
    val topicAgendaId: String?,
    revision: Long,
    content: String,
    included: Boolean,
    projectSelected: Boolean,
    citations: Set<ReviewCitation>,
    decisions: Set<ReviewDecision>,
    edited: Boolean,
    assignee: Assignee?,
    due: LocalDate?,
    taskId: String?,
    taskRevision: Long?,
    endedAt: Instant?,
    endedByApprovalId: String?,
) {
    var revision: Long = revision
        private set

    var content: String = content
        private set

    var included: Boolean = included
        private set

    var projectSelected: Boolean = projectSelected
        private set

    private val citationSet: MutableSet<ReviewCitation> = citations.toMutableSet()
    private val decisionSet: MutableSet<ReviewDecision> = decisions.toMutableSet()

    val citations: Set<ReviewCitation>
        get() = citationSet

    val decisions: Set<ReviewDecision>
        get() = decisionSet

    var edited: Boolean = edited
        private set

    var assignee: Assignee? = assignee
        private set

    var due: LocalDate? = due
        private set

    /** 확정이 이 할 일 항목을 승격한 할 일과 그 판. */
    var taskId: String? = taskId
        private set

    var taskRevision: Long? = taskRevision
        private set

    /** 지식 노드의 현재성이 끝난 시각. 동결 뒤에도 바뀔 수 있는 값은 이것과 [endedByApprovalId] 뿐이다. */
    var endedAt: Instant? = endedAt
        private set

    var endedByApprovalId: String? = endedByApprovalId
        private set

    fun linkTask(taskId: String, taskRevision: Long) {
        this.taskId = taskId
        this.taskRevision = taskRevision
    }

    /** 이미 끝난 노드는 처음 끝낸 확정을 유지한다. */
    fun end(at: Instant, approvalId: String) {
        if (endedAt != null) return
        endedAt = at
        endedByApprovalId = approvalId
    }

    fun toItem() = MeetingReviewItem(
        itemId,
        revision,
        kind,
        content,
        included,
        citationSet.sortedWith(compareBy({ it.segmentId }, { it.role })),
        originalProposalRef,
        authoredByUserId,
        edited,
        assignee,
        due,
        decisionSet.sortedBy { it.targetId },
        topicOrdinal,
        topicAgendaId,
        projectSelected,
    )

    fun update(next: MeetingReviewItem) {
        require(next.itemId == itemId && next.kind == kind && next.originalProposalRef == originalProposalRef) {
            "검토 항목의 정체성은 바꿀 수 없습니다."
        }
        revision = next.revision
        content = next.content
        included = next.included
        projectSelected = next.projectSelected
        citationSet.clear()
        citationSet.addAll(next.citations)
        edited = next.edited
        assignee = next.assignee
        due = next.due
        decisionSet.clear()
        decisionSet.addAll(next.decisions)
    }

    companion object {
        fun of(item: MeetingReviewItem) = restore(item, null, null, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            item: MeetingReviewItem,
            taskId: String?,
            taskRevision: Long?,
            endedAt: Instant?,
            endedByApprovalId: String?,
        ) = MeetingReviewItemRecord(
            item.itemId,
            item.kind,
            item.originalProposalRef,
            item.authoredByUserId,
            item.topicOrdinal,
            item.topicAgendaId,
            item.revision,
            item.content,
            item.included,
            item.projectSelected,
            item.citations.toSet(),
            item.decisions.toSet(),
            item.edited,
            item.assignee,
            item.due,
            taskId,
            taskRevision,
            endedAt,
            endedByApprovalId,
        )
    }
}
