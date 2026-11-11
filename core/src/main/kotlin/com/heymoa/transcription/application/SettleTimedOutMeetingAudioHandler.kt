package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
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
    private val metrics: TranscriptionMetrics,
    private val segments: TranscriptSegmentRepository,
    private val recordingUsage: RecordingUsagePort,
) {
    @Transactional
    fun settle(noteId: String, sessionId: String, deadline: Instant) {
        val (note, session) = sessions.lockNoteThenSession(notes, sessionId, noteId) ?: return
        if (note.meetingStatus != MeetingStatus.ENDED ||
            session.noteId != noteId ||
            session.endReason != TranscriptionSessionEndReason.MEETING_ENDED ||
            session.startedAt == null ||
            session.audioSamples != null ||
            session.endedAt?.isBefore(deadline) != true
        ) {
            return
        }

        // 스트림 봉인이 끝내 안 왔다. 그새 들어온 행으로 센다 — 봉인 전 행은 재봉인이 안 보므로 여기서 안 세면 빠진다.
        // 이 뒤에 들어오는 행은 재봉인(TranscriptionSessionLifecycleHandler.resealClosed)이 더한다
        val objects = audioObjects.findAllBySessionId(sessionId)
        val (audioSamples, objectSpan) = AudioObject.measure(objects, session.captureOriginSamples)
        session.recordAudio(audioSamples, maxOf(audioSamples, objectSpan))
        sessions.save(session)
        recordingUsage.settle(sessionId, note.projectId, audioSamples, closed = true)
        note.seal(RecordingSeal.TRUNCATED)
        // 전사된 곳까지는 서버가 받은 소리다
        val transcribedSpan = segments.maxEndedAtMs(sessionId)
            ?.let { (it - (session.noteOffsetMs ?: 0)).coerceAtLeast(0) * CaptureContract.SAMPLE_RATE / 1_000L }
            ?: 0
        val lost = AudioObject.missingSamples(objects, session.captureOriginSamples, transcribedSpan)
        metrics.sessionSealed(SealCause.SETTLE_TIMEOUT, MeetingAxis.msOf(lost), metrics.trafficOf(note.projectId))
        if (audioObjects.existsByNoteId(noteId)) note.markAudioRetained()
        // 아래 이벤트의 동기 소비자가 같은 트랜잭션에서 봉인·오디오 표시를 읽는다
        notes.save(note)
        events.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
    }
}
