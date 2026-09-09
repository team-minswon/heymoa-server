package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import com.heymoa.proposal.application.ProposalViewerQueryDao
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateMeetingReviewService(
    private val access: MeetingReviewAccessHandler,
    private val reviews: MeetingReviewRepository,
    private val proposals: ProposalViewerQueryDao,
    private val lifecycle: MeetingReviewLifecycleLog,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): MeetingReviewSnapshot {
        access.lockNote(userId, noteId)
        reviews.findByNoteId(noteId)?.let { return MeetingReviewSnapshot.of(it) }
        val items = proposals.findAllByNoteId(noteId).proposals.map {
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                it.kind,
                it.content,
                it.closeReason != com.heymoa.proposal.domain.ProposalCloseReason.RETRACTED,
                it.citations.map { citation -> ReviewCitation(citation.segmentId, citation.role) },
                ReviewOriginalProposalRef(it.proposalId, it.revision),
                null,
            )
        }
        val snapshot = MeetingReviewSnapshot.of(reviews.save(MeetingReview.create(noteId, items)))
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }
}
