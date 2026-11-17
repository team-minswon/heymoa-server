package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import org.springframework.stereotype.Component

@Component
class NoteParticipantHandler(private val noteQueryDao: NoteQueryDao) {
    fun resolve(noteId: String, participantIds: Collection<String>? = null): List<NoteParticipantInfo> =
        noteQueryDao.findParticipantsByNoteIds(listOf(noteId), participantIds).map { it.toInfo() }
}
