package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateOperationProjection
import com.heymoa.contextclassification.application.dto.ContextOperationCursor
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetContextCandidateOperationsService(
    private val noteRepository: NoteRepository,
    private val queryDao: ContextOperationFeedQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        noteId: String,
        since: ContextOperationCursor?,
        limit: Int,
    ): List<ContextCandidateOperationProjection> {
        noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        return queryDao.findOperationsAfter(noteId, since, limit)
    }
}
