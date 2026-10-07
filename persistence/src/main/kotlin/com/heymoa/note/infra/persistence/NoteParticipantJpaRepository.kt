package com.heymoa.note.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface NoteParticipantJpaRepository : JpaRepository<NoteParticipantEntity, String> {
    fun findAllByNoteId(noteId: String): List<NoteParticipantEntity>

    fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>)

    fun deleteAllByNoteIdAndGuestIdIn(noteId: String, guestIds: Collection<String>)

    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipantEntity?

    fun findByNoteIdAndGuestId(noteId: String, guestId: String): NoteParticipantEntity?

    fun findByNoteIdAndId(noteId: String, participantId: String): NoteParticipantEntity?

    fun findAllByIdIn(participantIds: Collection<String>): List<NoteParticipantEntity>

    fun deleteAllByIdIn(participantIds: Collection<String>)
}
