package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionHistoryProjection
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetContextCandidateRevisionsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val queryDao: ContextCandidateViewerQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        noteId: String,
        candidateId: String,
    ): ContextCandidateRevisionHistoryProjection {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return queryDao.findRevisionsByNoteIdAndCandidateId(noteId, candidateId) ?: throw NoteNotFoundException()
    }
}
