package com.heymoa.transcription.application

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

@Component
class InterruptOpenTranscriptionSessionHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteRepository: NoteRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val segmentRepository: TranscriptSegmentRepository,
    private val metrics: TranscriptionMetrics,
    private val productEvent: RecordNoteProductEventHandler,
    private val noteQueryDao: NoteQueryDao,
    private val usageClose: RecordingUsageCloseHandler,
) {
    fun interrupt(
        note: Note,
        session: TranscriptionSession,
        reason: TranscriptionSessionEndReason,
        closedAt: Instant,
    ): Boolean {
        val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
        val streamGone = reason == TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT || !session.leaseHeld(closedAt)
        val traffic = if (wasActive) metrics.trafficOf(note.projectId) else Traffic.USER
        if (wasActive && streamGone && session.audioSamples == null) {
            sealFromLeftovers(session, reason, traffic)
        }
        session.interrupt(reason, closedAt)
        sessionRepository.save(session)
        usageClose.close(session)
        note.pauseMeeting()
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        if (wasActive) {
            if (note.meetingStartedAt == null) {
                sessionRepository.findEarliestStartedAt(noteId)?.let(note::markMeetingStartedAt)
            }
            note.seal(RecordingSeal.TRUNCATED)
            metrics.sessionInterrupted(reason, Duration.between(session.startedAt ?: closedAt, closedAt), traffic)
            productEvent(
                ProductEventName.RECORDING_INTERRUPTED,
                noteId,
                session.startedByUserId,
                mapOf("reason" to reason.name.lowercase()),
            )
            if (audioObjectRepository.existsByNoteId(noteId)) note.markAudioRetained()
        }
        noteRepository.save(note)
        if (wasActive) {
            eventPublisher.publishEvent(
                NoteRecordingStoppedEvent(
                    noteId,
                    requireNotNull(session.id),
                    note.meetingStatus,
                    note.displayStartedAt,
                    session.recordedDurationMsAt(closedAt),
                    activeSessionStartedAt = null,
                ),
            )
        }
        return wasActive
    }

    fun expireReady(note: Note, session: TranscriptionSession, closedAt: Instant) {
        require(session.isReadyExpired(closedAt)) { "만료된 READY 세션만 닫습니다." }
        interrupt(note, session, TranscriptionSessionEndReason.READY_TIMEOUT, closedAt)
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(
                noteId,
                requireNotNull(session.id),
                note.meetingStatus,
                note.displayStartedAt,
                noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs,
                activeSessionStartedAt = null,
            ),
        )
    }

    private fun sealFromLeftovers(
        session: TranscriptionSession,
        reason: TranscriptionSessionEndReason,
        traffic: Traffic,
    ) {
        val sessionId = requireNotNull(session.id)
        val objects = audioObjectRepository.findAllBySessionId(sessionId)
        val (audioSamples, objectSpan) = AudioObject.measure(objects, session.captureOriginSamples)
        val sampleRate = session.sampleRate ?: CaptureContract.SAMPLE_RATE
        val segmentSpan = segmentRepository.maxEndedAtMs(sessionId)
            ?.let { (it - (session.noteOffsetMs ?: 0)).coerceAtLeast(0) * sampleRate / 1_000L }
            ?: 0
        session.recordAudio(audioSamples, maxOf(audioSamples, objectSpan, segmentSpan))
        val lost = AudioObject.missingSamples(objects, session.captureOriginSamples, segmentSpan)
        metrics.sessionSealed(SealCause.closedBy(reason), MeetingAxis.msOf(lost), traffic)
    }
}
