package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NoteParticipantRepositoryImpl(private val noteParticipantJpaRepository: NoteParticipantJpaRepository) :
    NoteParticipantRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 주인을 반영한다. 반환값은 넘긴 순서의 모델이다. */
    override fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant> {
        val entities = participants.map { participant ->
            participant.id
                ?.let { id ->
                    requireNotNull(noteParticipantJpaRepository.findByIdOrNull(id)) { "참여 기록이 없습니다: id=$id" }
                }
                ?.also { it.reflect(participant) }
                ?: NoteParticipantEntity.from(participant)
        }
        return noteParticipantJpaRepository.saveAll(entities).map { it.toDomain() }
    }

    override fun findAllByNoteId(noteId: String): List<NoteParticipant> =
        noteParticipantJpaRepository.findAllByNoteId(noteId).map { it.toDomain() }

    override fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>) =
        noteParticipantJpaRepository.deleteAllByNoteIdAndUserIdIn(noteId, userIds)

    override fun deleteAllByNoteIdAndGuestIdIn(noteId: String, guestIds: Collection<String>) =
        noteParticipantJpaRepository.deleteAllByNoteIdAndGuestIdIn(noteId, guestIds)

    override fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndUserId(noteId, userId)?.toDomain()

    override fun findByNoteIdAndGuestId(noteId: String, guestId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndGuestId(noteId, guestId)?.toDomain()

    override fun findByNoteIdAndId(noteId: String, participantId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndId(noteId, participantId)?.toDomain()

    override fun findAllByIdIn(participantIds: Collection<String>): List<NoteParticipant> =
        noteParticipantJpaRepository.findAllByIdIn(participantIds).map { it.toDomain() }

    override fun deleteAllByIdIn(participantIds: Collection<String>) =
        noteParticipantJpaRepository.deleteAllByIdIn(participantIds)

    override fun flush() = noteParticipantJpaRepository.flush()
}
