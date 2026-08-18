package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import org.springframework.stereotype.Repository

@Repository
class NoteParticipantRepositoryImpl(private val noteParticipantJpaRepository: NoteParticipantJpaRepository) :
    NoteParticipantRepository {
    override fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant> =
        noteParticipantJpaRepository.saveAll(participants)

    /**
     * 전체 교체가 지운 자리에 곧바로 넣기 때문에 **flush까지 해야 한다.**
     * Hibernate는 INSERT를 DELETE보다 먼저 내보내므로, flush 없이 두면 같은 (note_id, user_id)를
     * 다시 넣을 때 아직 살아 있는 행과 부딪혀 unique 제약 위반이 난다.
     */
    override fun deleteAllByNoteId(noteId: String) {
        noteParticipantJpaRepository.deleteAllByNoteId(noteId)
        noteParticipantJpaRepository.flush()
    }

    override fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant? =
        noteParticipantJpaRepository.findByNoteIdAndUserId(noteId, userId)
}
