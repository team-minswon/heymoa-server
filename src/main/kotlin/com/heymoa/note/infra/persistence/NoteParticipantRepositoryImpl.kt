package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import org.springframework.stereotype.Repository

@Repository
class NoteParticipantRepositoryImpl(private val noteParticipantJpaRepository: NoteParticipantJpaRepository) :
    NoteParticipantRepository {
    override fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant> =
        noteParticipantJpaRepository.saveAll(participants)

    override fun findAllByNoteId(noteId: String): List<NoteParticipant> =
        noteParticipantJpaRepository.findAllByNoteId(noteId)

    override fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>) =
        noteParticipantJpaRepository.deleteAllByNoteIdAndUserIdIn(noteId, userIds)

    override fun deleteAllByNoteIdAndGuestIdIn(noteId: String, guestIds: Collection<String>) =
        noteParticipantJpaRepository.deleteAllByNoteIdAndGuestIdIn(noteId, guestIds)

    override fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndUserId(noteId, userId)

    override fun findByNoteIdAndGuestId(noteId: String, guestId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndGuestId(noteId, guestId)

    override fun findByNoteIdAndId(noteId: String, participantId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndId(noteId, participantId)

    override fun findAllByIdIn(participantIds: Collection<String>): List<NoteParticipant> =
        noteParticipantJpaRepository.findAllByIdIn(participantIds)

    override fun deleteAllByIdIn(participantIds: Collection<String>) =
        noteParticipantJpaRepository.deleteAllByIdIn(participantIds)

    override fun flush() = noteParticipantJpaRepository.flush()
}
