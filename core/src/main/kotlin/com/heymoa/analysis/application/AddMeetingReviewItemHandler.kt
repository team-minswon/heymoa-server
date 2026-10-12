package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AddMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.note.application.AgendaRepository
import com.heymoa.shared.application.MeetingReviewLifecycle
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.transcription.application.TranscriptSegmentRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 검토 항목 추가의 공유 자리입니다. 사람의 추가([AddMeetingReviewItemService], 읽은 검토 판)와 에이전트의 추가([invoke], 판 없이
 * 잠근 시점의 판)가 같은 잠금·검사·저장을 지납니다. 판 충돌만 에이전트 쪽에서 사라지고, 확정·회의 종료 전은 그대로 거절합니다.
 */
@Component
class AddMeetingReviewItemHandler(
    private val access: MeetingReviewAccessHandler,
    private val segments: TranscriptSegmentRepository,
    private val assignees: AssigneeHandler,
    private val lifecycle: MeetingReviewLifecycle,
    private val requests: MeetingAnalysisRequestRepository,
    private val summaries: MeetingSummaryReader,
    private val reviews: MeetingReviewRepository,
    private val agendas: AgendaRepository,
) {
    /** 에이전트의 추가입니다. 검토를 잠근 뒤 그 시점의 판으로 더하므로, 승인 뒤 사람이 검토를 고쳤어도 충돌하지 않습니다. */
    @Transactional
    operator fun invoke(command: AddMeetingReviewItemCommand): Added {
        val review = access.lockReview(command.userId, command.noteId)
        return add(review, review.revision, command)
    }

    /** 잠근 검토에 사람이 쓴 항목 하나를 더하고 저장합니다. 새 항목의 ID 를 함께 돌려줍니다. */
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
        // 락을 쥔 채 읽습니다. 요약 조회와 같은 전제(최신 요청의 callback)를 씁니다. 재요청과 늦은 옛 callback 이 겹치는
        // 좁은 경주에서는 검토본과 최신 요약의 출처가 갈릴 수 있고, 그때는 조회도 같이 어긋나므로 여기서만 막지 않습니다.
        val topicAgendaId = command.topicOrdinal?.let { topicAgenda(noteId, it) }
        val itemId = TSID.Factory.getTsid().toString()
        review.add(
            expectedReviewVersion,
            MeetingReviewItem(
                itemId = itemId,
                revision = MeetingReviewItem.FIRST_REVISION,
                kind = command.kind,
                content = command.content,
                included = true,
                citations = command.citations.toList(),
                originalProposalRef = null,
                authoredByUserId = command.userId,
                assignee = command.assignee,
                due = command.due,
                topicOrdinal = command.topicOrdinal,
                topicAgendaId = topicAgendaId,
            ),
        )
        val snapshot = MeetingReviewSnapshot.of(reviews.save(review))
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return Added(snapshot, itemId)
    }

    /**
     * 주제 번호가 최신 요약에 있는지 보고, 그 주제가 노트 안건이면(안건 확정 요약) 안건 id 를 돌려줍니다. 옛 요약이면 null 입니다.
     * 안건 확정 요약의 주제 번호는 안건 행의 순서라 같은 번호의 행이 그 주제입니다.
     */
    private fun topicAgenda(noteId: String, ordinal: Int): String? {
        val region = requests.findLatestByNoteIdRequesting(
            noteId,
            MeetingAnalysisRegion.SUMMARY,
        )?.callbackBody?.let(summaries::summary)
        if (region?.status != MeetingRegionStatus.SUCCEEDED || ordinal !in region.topicOrdinals) {
            throw MeetingReviewInvalidException(MeetingReviewRejectReason.TOPIC_UNKNOWN)
        }
        return if (region.agenda?.settled == true) agendas.findAllByNoteId(noteId).getOrNull(ordinal - 1)?.id else null
    }

    /** 항목을 더한 검토본과 새 항목의 ID 입니다. */
    data class Added(val snapshot: MeetingReviewSnapshot, val itemId: String)
}
