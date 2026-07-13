package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteTranscriptService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptQueryDao: TranscriptQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): List<TranscriptSegmentProjection> {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return transcriptQueryDao.findAllByNoteId(noteId)
    }
}
