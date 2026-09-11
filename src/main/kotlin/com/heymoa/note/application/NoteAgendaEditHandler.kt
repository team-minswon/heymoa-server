package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteAgendaFrozenException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import org.springframework.stereotype.Component

@Component
class NoteAgendaEditHandler(private val access: NoteAccessHandler) {
    /** 노트 행을 잠그고 회의가 끝나지 않았는지 봅니다. 회의 종료도 같은 행을 잠가 종료와 안건 편집이 겹치지 않습니다. */
    fun lockEditable(userId: String, noteId: String): Note {
        val note = access.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw NoteAgendaFrozenException()
        return note
    }
}
