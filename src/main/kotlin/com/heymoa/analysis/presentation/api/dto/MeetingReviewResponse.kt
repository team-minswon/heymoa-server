package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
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
        ) = MeetingReviewResponse(
            noteId,
            snapshot.id,
            snapshot.revision,
            snapshot.items.map { MeetingReviewItemResponse.from(noteId, it, assignees, suggestions[it.itemId]) },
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
) {
    data class CitationResponse(val segmentId: String, val role: CitationRole)
    data class OriginalProposalResponse(val proposalId: String, val revision: Long)
    data class TargetResponse(val itemId: String, val revision: Long)

    /** 끝내자고 제안한 이 프로젝트의 지식 노드와 사람이 저장한 선택. 안 골랐으면 선택은 null 입니다. */
    data class ReplacementResponse(
        val target: TargetResponse,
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
    )

    data class AssigneeValueResponse(val value: AssigneeResponse?)
    data class DueValueResponse(val value: LocalDate?)

    companion object {
        fun from(
            noteId: String,
            item: MeetingReviewItem,
            assignees: Map<Assignee, ResolvedAssignee>,
            suggestions: MeetingReviewSuggestions?,
        ): MeetingReviewItemResponse {
            val decided = item.decisions.associate { it.targetId to it.decision }
            return MeetingReviewItemResponse(
                item.itemId, item.revision, item.kind, item.content, item.included,
                item.citations.map { CitationResponse(it.segmentId, it.role) },
                item.originalProposalRef?.let { OriginalProposalResponse(it.proposalId, it.revision) },
                item.authoredByUserId, item.edited,
                item.assignee?.let(assignees::get)?.let(AssigneeResponse::from), item.due,
                suggestions?.replacements.orEmpty().map {
                    ReplacementResponse(target(it.target), it.kind, it.label, it.reason, decided[it.target.itemId])
                },
                suggestions?.taskChanges.orEmpty().map {
                    taskChange(noteId, it, assignees, decided[it.target.itemId])
                },
            )
        }

        private fun target(reference: KnowledgeReference) = TargetResponse(reference.itemId, reference.revision)

        /** 풀리지 않는 담당(지워진 사람, 라벨이 아닌 화자 id)은 해제로 보이지 않게 담당 변경 자체를 뺍니다. */
        private fun taskChange(
            noteId: String,
            change: MeetingRelationsResult.TaskChange,
            assignees: Map<Assignee, ResolvedAssignee>,
            decision: MeetingSuggestionDecision?,
        ): TaskChangeResponse {
            val assignee = change.assignee?.let { box ->
                val reference = box.value ?: return@let AssigneeValueResponse(null)
                reference.toAssignee(noteId)?.let(assignees::get)?.let {
                    AssigneeValueResponse(AssigneeResponse.from(it))
                }
            }
            return TaskChangeResponse(
                target(change.target),
                change.status,
                assignee,
                change.due?.let { DueValueResponse(it.value) },
                change.reason,
                decision,
            )
        }
    }
}
