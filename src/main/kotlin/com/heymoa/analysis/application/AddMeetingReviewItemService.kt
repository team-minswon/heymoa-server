package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptSegmentRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

@Service
class AddMeetingReviewItemService(
    private val access: MeetingReviewAccessHandler,
    private val segments: TranscriptSegmentRepository,
    private val assignees: AssigneeHandler,
    private val lifecycle: MeetingReviewLifecycleLog,
    private val requests: MeetingAnalysisRequestRepository,
    private val summaries: MeetingSummaryReader,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        expectedReviewVersion: Long,
        kind: ProposalKind,
        content: String,
        citations: List<ReviewCitation> = emptyList(),
        assignee: Assignee? = null,
        due: LocalDate? = null,
        topicOrdinal: Int? = null,
    ): MeetingReviewSnapshot {
        val review = access.lockReview(userId, noteId)
        if (citations.any { segments.findByNoteIdAndId(noteId, it.segmentId) == null }) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.CITATION_SEGMENT_UNKNOWN)
        }
        if (!MeetingReviewItem.acceptsAssignee(kind) && (assignee != null || due != null)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_NOT_ALLOWED)
        }
        if (assignee != null && !assignees.assignableOnNote(userId, noteId, assignee)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_UNKNOWN)
        }
        // 락을 쥔 채 읽는다. 요약 조회와 같은 전제(최신 요청의 callback)를 쓴다. 재요청과 늦은 옛 callback 이 겹치는
        // 좁은 경주에서는 검토본과 최신 요약의 출처가 갈릴 수 있고, 그때는 조회도 같이 어긋나므로 여기서만 막지 않는다.
        if (topicOrdinal != null && !hasTopic(noteId, topicOrdinal)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.TOPIC_UNKNOWN)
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
                assignee = assignee,
                due = due,
                topicOrdinal = topicOrdinal,
            ),
        )
        val snapshot = MeetingReviewSnapshot.of(review)
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }

    private fun hasTopic(noteId: String, ordinal: Int): Boolean {
        val region = requests.findLatestByNoteIdRequesting(
            noteId,
            MeetingAnalysisRegion.SUMMARY,
        )?.callbackBody?.let(summaries::summary)
        return region?.status == MeetingRegionStatus.SUCCEEDED &&
            region.result?.clusters?.any { it.ordinal == ordinal } == true
    }
}
