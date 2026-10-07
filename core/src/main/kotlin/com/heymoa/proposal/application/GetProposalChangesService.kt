package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.dto.ProposalChangeProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class GetProposalChangesService(
    private val noteRepository: NoteRepository,
    private val feedQueryDao: ProposalChangeFeedQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(noteId: String, since: Long?, limit: Int): List<ProposalChangeProjection> {
        noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        return feedQueryDao.findChangesAfter(noteId, since, limit)
    }
}
