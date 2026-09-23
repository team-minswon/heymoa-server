package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** 종료된 스트림이 돌아오지 않으면 분석이 영원히 대기하지 않도록 오디오 정산을 끝낸다. */
@Component
class SettleTimedOutMeetingAudioHandler(
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val audioObjects: AudioObjectRepository,
    private val events: ApplicationEventPublisher,
) {
    @Transactional
    fun settle(noteId: String, sessionId: String, deadline: Instant) {
        val note = notes.findByIdForUpdate(noteId) ?: return
        val session = sessions.findByIdForUpdate(sessionId) ?: return
        if (note.meetingStatus != MeetingStatus.ENDED ||
            session.noteId != noteId ||
            session.endReason != TranscriptionSessionEndReason.MEETING_ENDED ||
            session.startedAt == null ||
            session.audioSamples != null ||
            session.endedAt?.isBefore(deadline) != true
        ) {
            return
        }

        // 실제 스트림 봉인이 아직 오지 않았다. 0은 시간 초과 시의 정산값이며, 늦은 봉인은
        // 실제 샘플 수로 다시 쓸 수 있다. S3에 먼저 저장된 오디오는 놓치지 않는다.
        session.recordAudio(0, 0)
        note.seal(RecordingSeal.TRUNCATED)
        if (audioObjects.existsByNoteId(noteId)) note.markAudioRetained()
        events.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
    }
}
