package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendasResult
import com.heymoa.note.application.exception.NoteAgendasClosedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.AgendaSettlement
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SettleNoteAgendasService(
    private val notes: NoteRepository,
    private val agendas: AgendaRepository,
    private val handler: NoteAgendasHandler,
) {
    @Transactional
    operator fun invoke(noteId: String, drafts: List<AgendaSettlement.Draft>, asOfSequence: Long?): NoteAgendasResult {
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        if (agendas.isAnalyzed(noteId)) throw NoteAgendasClosedException()
        return handler.replace(noteId, drafts, asOfSequence, AgendaSettlement.Writer.LiveSettle)
    }
}
