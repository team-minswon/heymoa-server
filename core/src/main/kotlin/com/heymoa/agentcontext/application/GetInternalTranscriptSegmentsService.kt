package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalNoteTranscriptSegments
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetInternalTranscriptSegmentsService(private val queryDao: InternalTranscriptSyncQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, after: Long, limit: Int): InternalNoteTranscriptSegments {
        val update = queryDao.findUpdate(noteId) ?: throw NoteNotFoundException()
        return InternalNoteTranscriptSegments(
            segments = queryDao.findSegmentsAfter(noteId, after, limit),
            meetingEnded = update.meetingEnded,
            boundarySequence = update.maxSequence.takeIf { update.meetingEnded },
        )
    }
}
