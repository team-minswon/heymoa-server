package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.NoteParticipant
import org.springframework.data.jpa.repository.JpaRepository

interface NoteParticipantJpaRepository : JpaRepository<NoteParticipant, String> {
    fun deleteAllByNoteId(noteId: String)

    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant?
}
