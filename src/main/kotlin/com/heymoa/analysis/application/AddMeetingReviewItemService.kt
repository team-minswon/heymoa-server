package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptSegmentRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AddMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val segments: TranscriptSegmentRepository,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        expectedReviewVersion: Long,
        kind: ProposalKind,
        content: String,
        citations: List<ReviewCitation> = emptyList(),
    ): MeetingReviewSnapshot {
        val review = access.lockReview(userId, noteId)
        review.requireVersion(expectedReviewVersion)
        if (content.isBlank() || citations.distinct().size != citations.size ||
            citations.any { segments.findByNoteIdAndId(noteId, it.segmentId) == null }
        ) {
            throw MeetingReviewInvalidException()
        }
        review.add(
            expectedReviewVersion,
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                kind,
                content,
                true,
                citations.toList(),
                null,
                userId,
            ),
        )
        return MeetingReviewSnapshot.of(review)
    }
}
