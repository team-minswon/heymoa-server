package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.dto.RelationEventPage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetRelationEventsService(private val notes: NoteRepository, private val queryDao: RelationEventQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, since: Long, limit: Int): RelationEventPage {
        notes.findById(noteId) ?: throw NoteNotFoundException()
        val events = queryDao.findAfter(noteId, since, limit + 1)
        val page = events.take(limit)
        return RelationEventPage(page, if (events.size > limit) page.last().sequence else null)
    }
}
