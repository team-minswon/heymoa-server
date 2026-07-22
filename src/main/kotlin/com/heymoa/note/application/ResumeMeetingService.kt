package com.heymoa.note.application

import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ResumeMeetingService(private val noteAccessHandler: NoteAccessHandler) {
    // 전사 세션 관여 없음 — 재개 후 web이 start-transcription을 재호출한다.
    @Transactional
    operator fun invoke(userId: String, noteId: String): MeetingStatus {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        note.resumeMeeting(userId)
        return note.meetingStatus
    }
}
