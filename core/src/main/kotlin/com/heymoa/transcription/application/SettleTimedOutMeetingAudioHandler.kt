package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.NoteWriteHandler
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class SettleTimedOutMeetingAudioHandler(
    private val notes: NoteRepository,
    private val noteWriter: NoteWriteHandler,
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
            !session.status.isTerminal() ||
            session.startedAt == null ||
            session.audioSamples != null ||
            session.endedAt?.isBefore(deadline) != true
        ) {
            return
        }

        val objects = audioObjects.findAllBySessionId(sessionId)
        val (audioSamples, objectSpan) = AudioObject.measure(objects, session.captureOriginSamples)
        session.recordAudio(audioSamples, maxOf(audioSamples, objectSpan))
        sessions.save(session)
        recordingUsage.settle(sessionId, audioSamples)
        note.seal(RecordingSeal.TRUNCATED)
        val transcribedSpan = segments.maxEndedAtMs(sessionId)
            ?.let { (it - (session.noteOffsetMs ?: 0)).coerceAtLeast(0) * CaptureContract.SAMPLE_RATE / 1_000L }
            ?: 0
        val lost = AudioObject.missingSamples(objects, session.captureOriginSamples, transcribedSpan)
        metrics.sessionSealed(SealCause.SETTLE_TIMEOUT, MeetingAxis.msOf(lost), metrics.trafficOf(note.projectId))
        if (audioObjects.existsByNoteId(noteId)) note.markAudioRetained()
        noteWriter.save(note)
        events.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
    }
}
