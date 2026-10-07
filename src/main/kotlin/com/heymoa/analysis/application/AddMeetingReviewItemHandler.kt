package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AddMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import com.heymoa.transcription.application.TranscriptSegmentRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 검토 항목 추가의 공유 자리입니다. 사람의 추가([AddMeetingReviewItemService], 읽은 검토 판)와 에이전트의 추가([invoke], 판 없이
 * 잠근 시점의 판)가 같은 잠금·검사를 지납니다. 판 충돌만 에이전트 쪽에서 사라지고, 확정·회의 종료 전은 그대로 거절합니다.
 */
@Component
class AddMeetingReviewItemHandler(
    private val access: MeetingReviewAccessHandler,
    private val segments: TranscriptSegmentRepository,
    private val assignees: AssigneeHandler,
    private val lifecycle: MeetingReviewLifecycleLog,
    private val requests: MeetingAnalysisRequestRepository,
    private val summaries: MeetingSummaryReader,
) {
    /** 에이전트의 추가입니다. 검토를 잠근 뒤 그 시점의 판으로 더하므로, 승인 뒤 사람이 검토를 고쳤어도 충돌하지 않습니다. */
    @Transactional
    operator fun invoke(command: AddMeetingReviewItemCommand): Added {
        val review = access.lockReview(command.userId, command.noteId)
        return add(review, review.revision, command)
    }

    /** 잠근 검토에 사람이 쓴 항목 하나를 더합니다. 새 항목의 ID 를 함께 돌려줍니다. */
    fun add(review: MeetingReview, expectedReviewVersion: Long, command: AddMeetingReviewItemCommand): Added {
        val noteId = command.noteId
        if (command.citations.any { segments.findByNoteIdAndId(noteId, it.segmentId) == null }) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.CITATION_SEGMENT_UNKNOWN)
        }
        if (!MeetingReviewItem.acceptsAssignee(command.kind) && (command.assignee != null || command.due != null)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_NOT_ALLOWED)
        }
        if (command.assignee != null && !assignees.assignableOnNote(command.userId, noteId, command.assignee)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.ASSIGNEE_UNKNOWN)
        }
        // 락을 쥔 채 읽는다. 요약 조회와 같은 전제(최신 요청의 callback)를 쓴다. 재요청과 늦은 옛 callback 이 겹치는
        // 좁은 경주에서는 검토본과 최신 요약의 출처가 갈릴 수 있고, 그때는 조회도 같이 어긋나므로 여기서만 막지 않는다.
        if (command.topicOrdinal != null && !hasTopic(noteId, command.topicOrdinal)) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.TOPIC_UNKNOWN)
        }
        val itemId = TSID.Factory.getTsid().toString()
        review.add(
            expectedReviewVersion,
            MeetingReviewItem(
                itemId,
                1,
                command.kind,
                command.content,
                true,
                command.citations.toList(),
                null,
                command.userId,
                assignee = command.assignee,
                due = command.due,
                topicOrdinal = command.topicOrdinal,
            ),
        )
        val snapshot = MeetingReviewSnapshot.of(review)
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return Added(snapshot, itemId)
    }

    private fun hasTopic(noteId: String, ordinal: Int): Boolean {
        val region = requests.findLatestByNoteIdRequesting(
            noteId,
            MeetingAnalysisRegion.SUMMARY,
        )?.callbackBody?.let(summaries::summary)
        return region?.status == MeetingRegionStatus.SUCCEEDED && ordinal in region.topicOrdinals
    }

    /** 항목을 더한 검토본과 새 항목의 ID 입니다. */
    data class Added(val snapshot: MeetingReviewSnapshot, val itemId: String)
}
