package com.heymoa.proposal.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.proposal.domain.RelationEvent
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteRelationsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val relations: ReadNoteRelationsHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): List<RelationEvent> {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return relations.open(noteId)
    }
}
