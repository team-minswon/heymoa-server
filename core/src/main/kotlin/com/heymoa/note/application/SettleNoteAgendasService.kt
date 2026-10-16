package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendasResult
import com.heymoa.note.application.exception.NoteAgendasClosedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.AgendaSettlement
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 중 ai 확정 일꾼이 안건 목록을 통째로 바꿉니다. 끝난 회의도 회의 뒤 분석이 안건을 쓰기 전까지는 받아 마지막 구간을
 * 마무리하게 합니다. 분석 callback 과 같은 노트 행을 잠가, 분석이 쓴 뒤(0개로 확정했어도)의 확정은 거절합니다.
 */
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
