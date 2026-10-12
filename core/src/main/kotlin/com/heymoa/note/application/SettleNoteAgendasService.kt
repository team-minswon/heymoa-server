package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendasResult
import com.heymoa.note.application.exception.NoteAgendasClosedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.AgendaSettlement
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회의 중 ai 확정 일꾼이 안건 목록을 통째로 바꿉니다. 회의 종료와 같은 노트 행을 잠가, 끝난 회의에는 쓰지 못합니다. */
@Service
class SettleNoteAgendasService(private val notes: NoteRepository, private val agendas: NoteAgendasHandler) {
    @Transactional
    operator fun invoke(noteId: String, drafts: List<AgendaSettlement.Draft>, asOfSequence: Long?): NoteAgendasResult {
        val note = notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        if (note.meetingStatus == MeetingStatus.ENDED) throw NoteAgendasClosedException()
        return agendas.replace(noteId, drafts, asOfSequence, AgendaSettlement.Writer.LiveSettle)
    }
}
