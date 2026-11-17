package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.NoteTidyStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.TranscriptQueryDao
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteTidyStatusService(
    private val access: NoteAccessHandler,
    private val reviews: MeetingReviewRepository,
    private val transcripts: TranscriptQueryDao,
    private val speakerAssignments: SpeakerAssignmentRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteTidyStatus {
        access.requireNoteMember(userId, noteId)
        val unnamed = unnamedSpeakerCount(noteId)
        val review = reviews.findByNoteId(noteId) ?: return NoteTidyStatus.noReview(unnamed)
        if (review.approvalId != null) return NoteTidyStatus.confirmed(unnamed)
        val included = review.items.filter { it.included }
        val incomplete = included.filter { MeetingReviewItem.acceptsAssignee(it.kind) }
            .filter { it.assignee == null || it.due == null }
            .map { NoteTidyStatus.IncompleteItem(it.itemId, it.content, it.assignee == null, it.due == null) }
        return NoteTidyStatus(
            unnamedSpeakerCount = unnamed,
            hasReview = true,
            confirmed = false,
            remainingItemCount = included.size,
            incompleteItems = incomplete,
        )
    }

    private fun unnamedSpeakerCount(noteId: String): Int {
        val byLabel = speakerAssignments.findAssignedByNoteId(noteId).associate { it.speakerLabel to it.participantId }
        return transcripts.findAllByNoteId(noteId)
            .filter { it.speakerLabel != null && (it.assignedParticipantId ?: byLabel[it.speakerLabel]) == null }
            .map { it.speakerLabel }.distinct().size
    }
}
