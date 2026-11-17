package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.shared.application.MeetingReviewLifecycle
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class CreateMeetingReviewHandler(
    private val reviews: MeetingReviewRepository,
    private val proposals: ProposalViewerQueryDao,
    private val lifecycle: MeetingReviewLifecycle,
    private val notes: NoteRepository,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun ensure(
        noteId: String,
        assignments: List<MeetingRelationsResult.Assignment> = emptyList(),
    ): MeetingReviewSnapshot {
        reviews.findByNoteId(noteId)?.let { return MeetingReviewSnapshot.of(it) }
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        reviews.findByNoteId(noteId)?.let { return MeetingReviewSnapshot.of(it) }
        val byProposal = assignments.associateBy { it.proposal.proposalId }
        val items = proposals.findAllByNoteId(noteId).proposals.map { proposal ->
            val assignment = byProposal[proposal.proposalId]
                ?.takeIf { proposal.kind == ProposalKind.ACTION_ITEM }
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                proposal.kind,
                proposal.content,
                proposal.closeReason != ProposalCloseReason.RETRACTED,
                proposal.citations.map { citation -> ReviewCitation(citation.segmentId, citation.role) },
                ReviewOriginalProposalRef(proposal.proposalId, proposal.revision),
                null,
                assignee = assignment?.assignee?.toAssignee(noteId),
                due = assignment?.due,
            )
        }
        val snapshot = MeetingReviewSnapshot.of(reviews.save(MeetingReview.create(noteId, items)))
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }
}
