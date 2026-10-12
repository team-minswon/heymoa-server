package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteAgendaRepository
import com.heymoa.note.domain.NoteAgenda
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NoteAgendaRepositoryImpl(private val jpa: NoteAgendaJpaRepository) : NoteAgendaRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 내용을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다. */
    override fun save(agenda: NoteAgenda): NoteAgenda {
        val entity = agenda.id
            ?.let { id -> requireNotNull(jpa.findByIdOrNull(id)) { "안건이 없습니다: id=$id" } }
            ?.also { it.reflect(agenda) }
            ?: NoteAgendaEntity.from(agenda)
        return jpa.save(entity).toDomain()
    }

    override fun findAllByNoteId(noteId: String): List<NoteAgenda> =
        jpa.findAllByNoteIdAndCreatedByIsNotNullOrderByIdAsc(noteId).map { it.toDomain() }

    override fun findByNoteIdAndId(noteId: String, agendaId: String): NoteAgenda? =
        jpa.findByNoteIdAndIdAndCreatedByIsNotNull(noteId, agendaId)?.toDomain()

    override fun delete(agenda: NoteAgenda) {
        agenda.id?.let(jpa::deleteById)
    }
}
