package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.EndBlock
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class EndMeetingHandler(
    private val noteQueryDao: NoteQueryDao,
    private val noteRepository: NoteRepository,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    data class Ended(val note: Note, val timing: NoteTimingSnapshot)

    fun end(locked: Note): Ended {
        val noteId = requireNotNull(locked.id)
        when (locked.endBlock { openSessionCleanupHandler.isRecording(noteId) }) {
            EndBlock.ALREADY_ENDED -> throw MeetingAlreadyEndedException()
            EndBlock.NOT_STARTED -> throw MeetingNotStartedException()
            EndBlock.RECORDING -> throw MeetingRecordingException()
            null -> Unit
        }
        locked.endMeeting(clock.instant())
        openSessionCleanupHandler.interruptOpenSession(locked, TranscriptionSessionEndReason.MEETING_ENDED)
        // PostgreSQL timestamp 는 마이크로초까지라, 메모리의 나노초 값을 응답하면 직후 GET 과 달라집니다. DB 가 저장한 그대로 되읽은 모델을 씁니다
        val note = noteRepository.saveAndRefresh(locked)
        val timing = noteQueryDao.findTimingSnapshotByNoteId(noteId)
        eventPublisher.publishEvent(
            NoteMeetingEndedEvent(
                noteId,
                note.meetingStatus,
                note.displayStartedAt,
                timing.recordedDurationMs,
                activeSessionStartedAt = null,
            ),
        )
        return Ended(note, timing)
    }
}
