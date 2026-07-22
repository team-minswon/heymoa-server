package com.heymoa.note.application

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class PauseMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): MeetingStatus {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        // EndMeetingService와 동일 관례: ACTIVE 전사 세션이 있으면 web이 녹음을 먼저 끊어야 한다.
        transcriptionSessionRepository.findOpenByNoteIdForUpdate(noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.ACTIVE) throw ActiveTranscriptionSessionException()
            open.interrupt(TranscriptionSessionEndReason.MEETING_PAUSED, clock.instant())
        }
        note.pauseMeeting(userId)
        return note.meetingStatus
    }
}
