package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import org.springframework.stereotype.Component

@Component
class ReadMeetingReviewSnapshotHandler(private val reviews: MeetingReviewRepository) {
    operator fun invoke(noteId: String, expected: Long, source: MeetingAnalysisSource): MeetingReviewSnapshot {
        val current = reviews.findByNoteIdForUpdate(noteId) ?: throw MeetingReviewNotFoundException()
        current.requireVersion(expected)
        val originals = source.contents.proposals.associateBy { it.proposalId }
        current.items.forEach { item ->
            item.originalProposalRef?.let { original ->
                val head = originals[original.proposalId]
                if (head?.revision != original.revision ||
                    (item.included && head.closeReason == com.heymoa.proposal.domain.ProposalCloseReason.RETRACTED)
                ) {
                    throw MeetingReviewConflictException()
                }
            }
        }
        return MeetingReviewSnapshot.of(current)
    }
}
