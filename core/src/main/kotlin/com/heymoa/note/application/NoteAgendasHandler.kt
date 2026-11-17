package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendasResult
import com.heymoa.note.application.exception.InvalidNoteAgendasException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.AgendaSettlement
import com.heymoa.shared.application.event.NoteAgendasChangedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class NoteAgendasHandler(
    private val notes: NoteRepository,
    private val agendas: AgendaRepository,
    private val proposals: NoteProposalReader,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun replace(
        noteId: String,
        drafts: List<AgendaSettlement.Draft>,
        asOfSequence: Long?,
        writer: AgendaSettlement.Writer,
    ): NoteAgendasResult {
        val known = proposals.read(noteId)
        val settled = when (
            val result = AgendaSettlement.settle(noteId, agendas.findAllByNoteId(noteId), drafts, writer, known.all)
        ) {
            is AgendaSettlement.Result.Rejected -> throw InvalidNoteAgendasException(result.rules)
            is AgendaSettlement.Result.Settled -> result.agendas
        }
        val saved = agendas.replaceAll(
            noteId,
            settled,
            asOfSequence,
            (writer as? AgendaSettlement.Writer.Analysis)?.requestId,
        )
        events.publishEvent(NoteAgendasChangedEvent(noteId, clock.instant()))
        log.info(
            "노트 안건 교체 완료: noteId={}, writer={}, count={}, asOfSequence={}",
            noteId,
            writer.javaClass.simpleName,
            saved.size,
            asOfSequence,
        )
        return NoteAgendasResult(asOfSequence, saved.map { it.without(known.retracted) })
    }

    @Transactional(readOnly = true)
    fun read(noteId: String): NoteAgendasResult {
        notes.findById(noteId) ?: throw NoteNotFoundException()
        val retracted = proposals.read(noteId).retracted
        return NoteAgendasResult(
            agendas.findAsOfSequence(noteId),
            agendas.findAllByNoteId(noteId).map { it.without(retracted) },
        )
    }
}
