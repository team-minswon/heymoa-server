package com.heymoa.note.application

import com.heymoa.note.domain.NoteParticipant

interface NoteParticipantRepository {
    fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant>

    fun deleteAllByNoteId(noteId: String)
}
