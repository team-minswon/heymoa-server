package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendasResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 노트 멤버가 안건 목록을 읽습니다. 회의 중과 회의 뒤가 같은 모양입니다. */
@Service
class ReadNoteAgendasService(private val access: NoteAccessHandler, private val agendas: NoteAgendasHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteAgendasResult {
        access.requireNoteMember(userId, noteId)
        return agendas.read(noteId)
    }
}
