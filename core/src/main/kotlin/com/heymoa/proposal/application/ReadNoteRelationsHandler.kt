package com.heymoa.proposal.application

import com.heymoa.proposal.domain.RelationEvent
import org.springframework.stereotype.Component

@Component
class ReadNoteRelationsHandler(private val queryDao: RelationEventQueryDao) {
    fun open(noteId: String): List<RelationEvent> = RelationEvent.open(queryDao.findOpeningAndClosing(noteId))

    fun hasEvents(noteId: String): Boolean = queryDao.existsByNoteId(noteId)
}
