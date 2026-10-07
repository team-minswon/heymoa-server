package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.NoteParticipant
import org.springframework.data.jpa.repository.JpaRepository

interface NoteParticipantJpaRepository : JpaRepository<NoteParticipant, String> {
    fun findAllByNoteId(noteId: String): List<NoteParticipant>

    fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>)

    fun deleteAllByNoteIdAndGuestIdIn(noteId: String, guestIds: Collection<String>)

    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant?

    fun findByNoteIdAndGuestId(noteId: String, guestId: String): NoteParticipant?

    fun findByNoteIdAndId(noteId: String, participantId: String): NoteParticipant?

    fun findAllByIdIn(participantIds: Collection<String>): List<NoteParticipant>

    fun deleteAllByIdIn(participantIds: Collection<String>)
}
