package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteAgendaFrozenException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.event.NoteAgendasChangedEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class NoteAgendaEditHandler(
    private val access: NoteAccessHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** 노트 행을 잠그고 회의가 끝나지 않았는지 봅니다. 회의 종료도 같은 행을 잠가 종료와 안건 편집이 겹치지 않습니다. */
    fun lockEditable(userId: String, noteId: String): Note {
        val note = access.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw NoteAgendaFrozenException()
        return note
    }

    /**
     * 사전 안건 CRUD 도 정본 행을 바꾸므로, 노트 토픽을 구독한 화면이 다시 읽도록 확정과 같은 `agendas.changed` 를 냅니다.
     * 옛 CRUD 를 지우는 server ② 까지의 호환입니다.
     */
    fun changed(noteId: String) {
        events.publishEvent(NoteAgendasChangedEvent(noteId, clock.instant()))
    }
}
