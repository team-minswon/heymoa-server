package com.heymoa.analysis.domain

import com.heymoa.shared.domain.ProposalKind
import java.time.Instant
import java.time.LocalDate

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

    var taskId: String? = taskId
        private set

    var taskRevision: Long? = taskRevision
        private set

    var endedAt: Instant? = endedAt
        private set

    var endedByApprovalId: String? = endedByApprovalId
        private set

    fun linkTask(taskId: String, taskRevision: Long) {
        this.taskId = taskId
        this.taskRevision = taskRevision
    }

    fun end(at: Instant, approvalId: String?) {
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
