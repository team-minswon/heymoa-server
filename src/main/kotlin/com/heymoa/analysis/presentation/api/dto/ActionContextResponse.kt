package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.analysis.application.dto.ActionContext
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import java.time.Instant
import java.time.LocalDate

@JsonInclude(JsonInclude.Include.ALWAYS)
data class ActionContextResponse(
    val projectId: String,
    val noteId: String,
    val reviewId: String,
    val reviewRevision: Long,
    val item: Item,
    val utterances: List<Utterance>,
    val segmentBindings: List<SegmentBinding>,
    val history: List<Item>?,
    val meetingTime: Instant?,
    val truncated: Boolean,
) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    data class Item(
        val itemId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val included: Boolean,
        val citations: List<Citation>,
        val originalProposalRef: OriginalProposal?,
        val assignee: AssigneeResponse?,
        val due: LocalDate?,
    )

    data class Citation(val segmentId: String, val role: CitationRole)
    data class OriginalProposal(val proposalId: String, val revision: Long)
    data class Utterance(val id: String, val sequence: Long, val text: String)

    @JsonInclude(JsonInclude.Include.ALWAYS)
    data class SegmentBinding(
        val segmentId: String,
        val speakerLabel: String?,
        val confirmed: Boolean,
        val participantId: String?,
        val userId: String?,
        val name: String?,
    )

    companion object {
        fun from(result: ActionContext, assignees: Map<Assignee, ResolvedAssignee>) = ActionContextResponse(
            result.projectId, result.noteId, result.reviewId, result.reviewRevision, item(result.item, assignees),
            result.segments.map { Utterance(it.segmentId, it.sequence, it.text) },
            result.segments.map {
                SegmentBinding(it.segmentId, it.speakerLabel, it.confirmed, it.participantId, it.userId, it.name)
            },
            history = null, meetingTime = null, truncated = result.truncated,
        )

        private fun item(item: MeetingReviewItem, assignees: Map<Assignee, ResolvedAssignee>) = Item(
            item.itemId, item.revision, item.kind, item.content, item.included,
            item.citations.map { citation(it) }, item.originalProposalRef?.let { original(it) },
            item.assignee?.let(assignees::get)?.let(AssigneeResponse::from), item.due,
        )

        private fun citation(value: ReviewCitation) = Citation(value.segmentId, value.role)
        private fun original(value: ReviewOriginalProposalRef) = OriginalProposal(value.proposalId, value.revision)
    }
}
