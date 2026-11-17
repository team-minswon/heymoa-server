package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.domain.ReviewTaskChange
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant
import java.time.LocalDate

data class MeetingReviewResponse(
    val noteId: String,
    val reviewId: String,
    val reviewVersion: Long,
    val items: List<MeetingReviewItemResponse>,
) {
    companion object {
        fun from(
            noteId: String,
            snapshot: MeetingReviewSnapshot,
            assignees: Map<Assignee, ResolvedAssignee>,
            suggestions: Map<String, MeetingReviewSuggestions>,
            targets: Map<String, KnowledgeNodeOrigin>,
            taskOrigins: Map<String, ReviewOriginalProposalRef>,
        ) = MeetingReviewResponse(
            noteId,
            snapshot.id,
            snapshot.revision,
            snapshot.items.map {
                MeetingReviewItemResponse.from(noteId, it, assignees, suggestions[it.itemId], targets, taskOrigins)
            },
        )
    }
}

data class MeetingReviewItemResponse(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val included: Boolean,
    val citations: List<CitationResponse>,
    val originalProposalRef: OriginalProposalResponse?,
    val authoredByUserId: String?,
    val edited: Boolean,
    val assignee: AssigneeResponse?,
    val due: LocalDate?,
    val replacements: List<ReplacementResponse>,
    val taskChanges: List<TaskChangeResponse>,
    val suggestedAssignment: SuggestedAssignmentResponse?,
    val decisions: List<DecisionResponse> = emptyList(),
    val projectSelected: Boolean = false,
) {
    data class DecisionResponse(
        val targetId: String,
        val decision: MeetingSuggestionDecision,
        val taskChange: TaskChangeDraftResponse?,
    )

    data class CitationResponse(val segmentId: String, val role: CitationRole)
    data class OriginalProposalResponse(val proposalId: String, val revision: Long)

    /** 할 일 변경 제안의 대상 할 일. [originalProposalRef] 는 그 할 일을 만든 검토 항목의 원래 명제이고, 없으면 null 입니다. */
    data class TargetResponse(
        val itemId: String,
        val revision: Long,
        val originalProposalRef: OriginalProposalResponse?,
    )

    data class ReplacementTargetResponse(
        val itemId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val noteId: String?,
        val noteTitle: String?,
        val approvedAt: Instant,
        val endedAt: Instant?,
        /** 이 노드가 된 검토 항목의 원래 명제. 사람이 더한 항목이면 null 입니다. */
        val originalProposalRef: OriginalProposalResponse?,
    )

    /** 대체 제안과 사람이 저장한 선택. 안 골랐으면 선택은 null 입니다. */
    data class ReplacementResponse(
        val target: ReplacementTargetResponse,
        val kind: String,
        val label: String,
        val reason: String,
        val decision: MeetingSuggestionDecision?,
    )

    /** 기존 할 일 변경 제안. 필드가 null 이면 그대로이고, 담당·기한의 `value` 가 null 이면 해제입니다. */
    data class TaskChangeResponse(
        val target: TargetResponse,
        val status: KnowledgeTaskStatus?,
        val assignee: AssigneeValueResponse?,
        val due: DueValueResponse?,
        val reason: String,
        val decision: MeetingSuggestionDecision?,
        val draft: TaskChangeDraftResponse? = null,
    )

    data class SuggestedAssignmentResponse(val assignee: AssigneeResponse?, val due: LocalDate?)

    data class AssigneeValueResponse(val value: AssigneeResponse?)
    data class DueValueResponse(val value: LocalDate?)

    data class TaskChangeDraftResponse(
        val expectedRevision: Long,
        val status: KnowledgeTaskStatus?,
        val assignee: DraftAssigneeValueResponse?,
        val due: DueValueResponse?,
    ) {
        companion object {
            fun from(draft: ReviewTaskChange) = TaskChangeDraftResponse(
                draft.expectedRevision,
                draft.status,
                draft.assignee?.let { DraftAssigneeValueResponse(it.value?.let(DraftAssigneeResponse::from)) },
                draft.due?.let { DueValueResponse(it.value) },
            )
        }
    }

    data class DraftAssigneeValueResponse(val value: DraftAssigneeResponse?)
    data class DraftAssigneeResponse(val type: AssigneeType, val id: String?, val label: String?) {
        companion object {
            fun from(assignee: Assignee) = DraftAssigneeResponse(
                assignee.type,
                assignee.id.takeIf { assignee.person },
                assignee.label,
            )
        }
    }

    companion object {
        fun from(
            noteId: String,
            item: MeetingReviewItem,
            assignees: Map<Assignee, ResolvedAssignee>,
            suggestions: MeetingReviewSuggestions?,
            targets: Map<String, KnowledgeNodeOrigin>,
            taskOrigins: Map<String, ReviewOriginalProposalRef>,
        ): MeetingReviewItemResponse {
            val decided = item.decisions.associate { it.targetId to it.decision }
            val drafts = item.decisions.mapNotNull { choice ->
                choice.taskChange?.let { choice.targetId to it }
            }.toMap()
            return MeetingReviewItemResponse(
                item.itemId, item.revision, item.kind, item.content, item.included,
                item.citations.map { CitationResponse(it.segmentId, it.role) },
                item.originalProposalRef?.let(::originalProposal),
                item.authoredByUserId, item.edited,
                item.assignee?.let(assignees::get)?.let(AssigneeResponse::from), item.due,
                suggestions?.replacements.orEmpty().map {
                    ReplacementResponse(
                        replacementTarget(targets.getValue(it.target.itemId)),
                        it.kind,
                        it.label,
                        it.reason,
                        decided[it.target.itemId],
                    )
                },
                suggestions?.taskChanges.orEmpty().map {
                    taskChange(noteId, it, assignees, decided[it.target.itemId], taskOrigins[it.target.itemId])
                        .copy(draft = drafts[it.target.itemId]?.let(TaskChangeDraftResponse::from))
                },
                suggestions?.assignment?.let { assignment ->
                    SuggestedAssignmentResponse(
                        assignment.assignee?.toAssignee(noteId)?.let(assignees::get)?.let(AssigneeResponse::from),
                        assignment.due,
                    )
                },
                item.decisions.map { choice ->
                    DecisionResponse(
                        choice.targetId,
                        choice.decision,
                        choice.taskChange?.let(TaskChangeDraftResponse::from),
                    )
                },
                item.projectSelected,
            )
        }

        private fun replacementTarget(origin: KnowledgeNodeOrigin) = ReplacementTargetResponse(
            origin.itemId,
            origin.revision,
            origin.kind,
            origin.content,
            origin.noteId,
            origin.noteTitle,
            origin.approvedAt,
            origin.endedAt,
            origin.originalProposalRef?.let(::originalProposal),
        )

        private fun originalProposal(ref: ReviewOriginalProposalRef) =
            OriginalProposalResponse(ref.proposalId, ref.revision)

        private fun taskChange(
            noteId: String,
            change: MeetingRelationsResult.TaskChange,
            assignees: Map<Assignee, ResolvedAssignee>,
            decision: MeetingSuggestionDecision?,
            origin: ReviewOriginalProposalRef?,
        ): TaskChangeResponse {
            val assignee = change.assignee?.let { box ->
                val reference = box.value ?: return@let AssigneeValueResponse(null)
                reference.toAssignee(noteId)?.let(assignees::get)?.let {
                    AssigneeValueResponse(AssigneeResponse.from(it))
                }
            }
            return TaskChangeResponse(
                TargetResponse(change.target.itemId, change.target.revision, origin?.let(::originalProposal)),
                change.status,
                assignee,
                change.due?.let { DueValueResponse(it.value) },
                change.reason,
                decision,
            )
        }
    }
}
