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

    override fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndUserId(noteId, userId)
}
