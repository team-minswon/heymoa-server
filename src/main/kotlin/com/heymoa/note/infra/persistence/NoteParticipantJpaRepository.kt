package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.NoteParticipant
import org.springframework.data.jpa.repository.JpaRepository

interface NoteParticipantJpaRepository : JpaRepository<NoteParticipant, String> {
    fun findAllByNoteId(noteId: String): List<NoteParticipant>

    fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>)

    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant?
}
