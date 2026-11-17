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
    @Transactional
    operator fun invoke(command: AddMeetingReviewItemCommand): Added {
        val review = access.lockReview(command.userId, command.noteId)
        return add(review, review.revision, command)
    }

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

    data class Added(val snapshot: MeetingReviewSnapshot, val itemId: String)
}
