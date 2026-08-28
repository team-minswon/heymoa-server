package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateViewerProjection
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetContextCandidatesService(
    private val noteAccessHandler: NoteAccessHandler,
    private val queryDao: ContextCandidateViewerQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): ContextCandidateViewerProjection {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return queryDao.findAllByNoteId(noteId)
    }
}
