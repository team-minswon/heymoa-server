package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind

data class MeetingReviewResponse(
    val noteId: String,
    val reviewId: String,
    val reviewVersion: Long,
    val items: List<MeetingReviewItemResponse>,
) {
    companion object {
        fun from(noteId: String, snapshot: MeetingReviewSnapshot) = MeetingReviewResponse(
            noteId,
            snapshot.id,
            snapshot.revision,
            snapshot.items.map(MeetingReviewItemResponse::from),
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
    val assigneeText: String?,
    val dueText: String?,
) {
    data class CitationResponse(val segmentId: String, val role: CitationRole)
    data class OriginalProposalResponse(val proposalId: String, val revision: Long)

    companion object {
        fun from(item: MeetingReviewItem) = MeetingReviewItemResponse(
            item.itemId, item.revision, item.kind, item.content, item.included,
            item.citations.map { CitationResponse(it.segmentId, it.role) },
            item.originalProposalRef?.let { OriginalProposalResponse(it.proposalId, it.revision) },
            item.authoredByUserId, item.edited, item.assigneeText, item.dueText,
        )
    }
}
