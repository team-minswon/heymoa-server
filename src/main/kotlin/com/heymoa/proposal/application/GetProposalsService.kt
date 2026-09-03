package com.heymoa.proposal.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.proposal.application.dto.ProposalViewerProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class GetProposalsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val viewerQueryDao: ProposalViewerQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(userId: String, noteId: String): ProposalViewerProjection {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return viewerQueryDao.findAllByNoteId(noteId)
    }
}
