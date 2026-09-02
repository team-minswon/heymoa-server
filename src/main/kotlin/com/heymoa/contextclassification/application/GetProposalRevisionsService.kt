package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalRevisionHistoryProjection
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class GetProposalRevisionsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val viewerQueryDao: ProposalViewerQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(userId: String, noteId: String, proposalId: String): ProposalRevisionHistoryProjection {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return viewerQueryDao.findRevisions(noteId, proposalId) ?: throw NoteNotFoundException()
    }
}
