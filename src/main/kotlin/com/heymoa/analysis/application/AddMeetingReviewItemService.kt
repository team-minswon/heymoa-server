package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptSegmentRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AddMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val segments: TranscriptSegmentRepository,
    private val lifecycle: MeetingReviewLifecycleLog,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        expectedReviewVersion: Long,
        kind: ProposalKind,
        content: String,
        citations: List<ReviewCitation> = emptyList(),
        assigneeText: String? = null,
        dueText: String? = null,
    ): MeetingReviewSnapshot {
        val review = access.lockReview(userId, noteId)
        review.requireVersion(expectedReviewVersion)
        if (citations.any { segments.findByNoteIdAndId(noteId, it.segmentId) == null }) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.CITATION_SEGMENT_UNKNOWN)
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
                assigneeText = assigneeText,
                dueText = dueText,
            ),
        )
        val snapshot = MeetingReviewSnapshot.of(review)
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }
}
