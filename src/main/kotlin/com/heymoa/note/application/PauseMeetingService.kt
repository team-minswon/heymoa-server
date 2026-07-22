package com.heymoa.note.application

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PauseMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): MeetingStatus {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        openSessionCleanupHandler.interruptOpenSession(noteId, TranscriptionSessionEndReason.MEETING_PAUSED)
        note.pauseMeeting(userId)
        return note.meetingStatus
    }
}
