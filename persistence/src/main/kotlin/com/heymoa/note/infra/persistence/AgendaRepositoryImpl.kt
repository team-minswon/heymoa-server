package com.heymoa.note.infra.persistence

import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.domain.Agenda
import org.springframework.stereotype.Repository

@Repository
class AgendaRepositoryImpl(private val agendas: NoteAgendaJpaRepository, private val notes: NoteJpaRepository) :
    AgendaRepository {
    override fun findAllByNoteId(noteId: String): List<Agenda> =
        agendas.findAllByNoteIdOrderByOrdinalAscIdAsc(noteId).map { it.toAgenda() }

    override fun findAsOfSequence(noteId: String): Long? = notes.findAgendaAsOfSequence(noteId)

    override fun isAnalyzed(noteId: String): Boolean = notes.findAgendaAnalysisRequestId(noteId) != null

    /** 이어 쓴 안건은 그 행을 고치고, 새 안건은 넣고, 목록에서 빠진 행은 지운다. 순서는 목록의 자리다. */
    override fun replaceAll(
        noteId: String,
        agendas: List<Agenda>,
        asOfSequence: Long?,
        analysisRequestId: String?,
    ): List<Agenda> {
        val existing = this.agendas.findAllByNoteIdOrderByOrdinalAscIdAsc(noteId).associateBy { it.id }
        val kept = agendas.mapNotNull { it.id }.toSet()
        this.agendas.deleteAll(existing.values.filter { it.id !in kept })
        val saved = agendas.mapIndexed { ordinal, agenda ->
            agenda.id?.let { id -> requireNotNull(existing[id]) { "노트에 없는 안건입니다: agendaId=$id" } }
                ?.apply { reflect(agenda, ordinal) }
                ?: NoteAgendaEntity.from(agenda, ordinal)
        }.let(this.agendas::saveAll)
        notes.updateAgendaSettlement(noteId, asOfSequence, analysisRequestId)
        return saved.map { it.toAgenda() }
    }
}
