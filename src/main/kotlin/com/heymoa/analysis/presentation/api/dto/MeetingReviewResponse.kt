package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReviewItem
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
        fun from(noteId: String, snapshot: MeetingReviewSnapshot, assignees: Map<Assignee, ResolvedAssignee>) =
            MeetingReviewResponse(
                noteId,
                snapshot.id,
                snapshot.revision,
                snapshot.items.map { MeetingReviewItemResponse.from(it, assignees) },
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
) {
    data class CitationResponse(val segmentId: String, val role: CitationRole)
    data class OriginalProposalResponse(val proposalId: String, val revision: Long)

    companion object {
        fun from(item: MeetingReviewItem, assignees: Map<Assignee, ResolvedAssignee>) = MeetingReviewItemResponse(
            item.itemId, item.revision, item.kind, item.content, item.included,
            item.citations.map { CitationResponse(it.segmentId, it.role) },
            item.originalProposalRef?.let { OriginalProposalResponse(it.proposalId, it.revision) },
            item.authoredByUserId, item.edited,
            item.assignee?.let(assignees::get)?.let(AssigneeResponse::from), item.due,
        )
    }
}
