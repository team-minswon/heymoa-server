package com.heymoa.note.application.dto

import com.heymoa.note.domain.NoteAgenda
import java.time.Instant

data class NoteAgendaResult(val agendaId: String, val content: String, val createdBy: String, val createdAt: Instant) {
    companion object {
        fun from(agenda: NoteAgenda) = NoteAgendaResult(
            requireNotNull(agenda.id),
            agenda.content,
            agenda.createdBy,
            requireNotNull(agenda.createdAt) { "저장된 안건의 생성 시각이 없습니다." },
        )
    }
}
