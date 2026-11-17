package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.NoteWriteHandler
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptionSession
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Component
class TranscriptionSessionLifecycleHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val clock: Clock,
    private val eventPublisher: ApplicationEventPublisher,
    private val noteRepository: NoteRepository,
    private val noteWriter: NoteWriteHandler,
    private val audioObjectRepository: AudioObjectRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val metrics: TranscriptionMetrics,
    private val productEvent: RecordNoteProductEventHandler,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val recordingUsage: RecordingUsagePort,
    private val usageClose: RecordingUsageCloseHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
    fun attach(userId: String, sessionId: String, clientInstanceId: String?): AttachedTranscriptionSession {
        val noteId = sessionRepository.findNoteIdById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        requireSessionOwner(session, userId)
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw MeetingAlreadyEndedException()
        }
        val now = clock.instant()
        when (session.status) {
            TranscriptionSessionStatus.READY -> activate(note, session, now)

            TranscriptionSessionStatus.ACTIVE -> if (session.heldByAnotherDevice(clientInstanceId, now)) {
                throw SessionHeldByAnotherDeviceException()
            }

            else -> throw TranscriptionSessionNotActiveException()
        }
        if (session.finalChunkSeq != null) {
            return AttachedTranscriptionSession(
                sessionId,
                noteId,
                session.ownerEpoch,
                session.noteOffsetMs ?: 0,
                ChunkSeqCoverage.throughSeqOf(audioObjectRepository.findAllBySessionId(sessionId)),
                session.captureOriginSamples,
                stopping = true,
            )
        }
        session.attach(clientInstanceId, now)
        sessionRepository.save(session)
        val handoverFromEpoch = session.handoverFromEpoch?.takeIf {
            it == session.ownerEpoch - 1 || session.handoverCutMs == null
        }
        if (handoverFromEpoch != null && session.handoverCutMs == null) {
            sessionRepository.acceptHandover(sessionId, session.ownerEpoch)
        }
        return AttachedTranscriptionSession(
            sessionId = sessionId,
            noteId = noteId,
            epoch = session.ownerEpoch,
            noteOffsetMs = session.noteOffsetMs ?: 0,
            durableThroughSeq = ChunkSeqCoverage.throughSeqOf(audioObjectRepository.findAllBySessionId(sessionId)),
            captureOriginSamples = captureOriginAtAttach(session),
            transcribedThroughMs = segmentRepository.maxEndedAtMs(sessionId),
            startedAt = session.startedAt,
            handoverFromEpoch = handoverFromEpoch,
            traffic = metrics.trafficOf(note.projectId),
        )
    }

    private fun captureOriginAtAttach(session: TranscriptionSession): Long? {
        session.captureOriginSamples?.let { return it }
        val sessionId = requireNotNull(session.id)
        val derived = audioObjectRepository.captureOriginSamples(sessionId) ?: return null
        return sessionRepository.fixCaptureOrigin(sessionId, derived)
    }

    private fun activate(note: Note, session: TranscriptionSession, now: Instant) {
        val noteId = session.noteId
        val sessionId = requireNotNull(session.id)
        if (session.isReadyExpired(now)) {
            interruptHandler.expireReady(note, session, now)
            throw TranscriptionSessionNotActiveException()
        }
        session.activate(
            now,
            originAtActivation(noteId),
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )
        sessionRepository.save(session)
        if (note.meetingStartedAt == null) {
            note.markMeetingStartedAt(sessionRepository.findEarliestStartedAt(noteId) ?: now)
            noteWriter.save(note)
        }
        eventPublisher.publishEvent(
            NoteRecordingStartedEvent(
                noteId,
                sessionId,
                note.meetingStatus,
                note.displayStartedAt,
                session.noteOffsetMs ?: 0,
                now,
            ),
        )
    }

    private fun originAtActivation(noteId: String): Long = MeetingAxis.lengthMs(
        sessionRepository.findAllByNoteIdOrderByStartedAt(noteId).filter {
            it.endedAt != null
        }.mapNotNull { ended ->
            if (ended.captureSpanSamples != null || ended.startedAt == null) return@mapNotNull ended.axisSpan()
            val objects = audioObjectRepository.findAllBySessionId(requireNotNull(ended.id))
            val (_, objectSpan) = AudioObject.measure(objects, ended.captureOriginSamples)
            ended.axisSpan(captureSpanSamples = objectSpan.takeIf { it > 0 })
        },
    )

    private fun requireSessionOwner(session: TranscriptionSession, userId: String) {
        val owner = session.startedByUserId ?: return
        if (owner != userId) {
            throw NotSessionOwnerException()
        }
    }

    @Transactional
    fun renewLease(sessionId: String, epoch: Int): LeaseState {
        val now = clock.instant()
        if (sessionRepository.renewLease(sessionId, epoch, now, now.plus(TranscriptionSession.LEASE_TTL))) {
            return LeaseState.HELD
        }
        return when {
            sessionRepository.isActive(sessionId) -> LeaseState.SUPERSEDED
            sessionRepository.findNoteIdById(sessionId) == null -> LeaseState.DELETED
            else -> LeaseState.CLOSED
        }
    }

    @Transactional
    fun beginStop(sessionId: String, epoch: Int, finalChunkSeq: Int): Boolean {
        val (_, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (session.status != TranscriptionSessionStatus.ACTIVE || session.ownerEpoch != epoch) return false
        if (session.finalChunkSeq != null && session.finalChunkSeq != finalChunkSeq) return false
        session.recordFinalChunkSeq(finalChunkSeq)
        sessionRepository.save(session)
        return true
    }

    @Transactional
    fun sealAudio(
        sessionId: String,
        finalChunkSeq: Int?,
        durableThroughSeq: Int,
        captureSpanHint: Long,
        epoch: Int? = null,
        receivedSpanSamples: Long = captureSpanHint,
        cause: SealCause,
    ) {
        val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId) ?: return
        val noteId = session.noteId
        if (epoch != null && session.ownerEpoch != epoch) return
        val objects = audioObjectRepository.findAllBySessionId(sessionId)
        val (audioSamples, objectSpan) = AudioObject.measure(objects, session.captureOriginSamples)
        val throughSeq = ChunkSeqCoverage(durableThroughSeq).apply {
            objects.forEach { add(it.firstChunkSeq, it.lastChunkSeq) }
        }.throughSeq
        val seal = when {
            finalChunkSeq == null -> RecordingSeal.TRUNCATED
            finalChunkSeq < 0 || throughSeq >= finalChunkSeq -> RecordingSeal.COMPLETE
            else -> RecordingSeal.TRUNCATED
        }
        val wasUnsealed = session.audioSamples == null
        val firstRetainedAudio = !note.audioRetained && audioSamples > 0
        session.recordAudio(audioSamples, maxOf(audioSamples, objectSpan, captureSpanHint))
        recordingUsage.settle(sessionId, audioSamples)
        if (wasUnsealed) {
            val lost =
                AudioObject.missingSamples(
                    objects,
                    session.captureOriginSamples,
                    receivedSpanSamples,
                    durableThroughSeq,
                )
            metrics.sessionSealed(cause.judged(seal), MeetingAxis.msOf(lost), metrics.trafficOf(note.projectId))
        }
        if (finalChunkSeq != null) session.recordFinalChunkSeq(finalChunkSeq)
        sessionRepository.save(session)
        if (audioSamples > 0) note.markAudioRetained()
        note.seal(seal)
        noteWriter.save(note)
        log.atLevel(if (seal == RecordingSeal.TRUNCATED) Level.WARN else Level.INFO).log(
            "전사 세션 봉인: sessionId={}, seal={}, finalChunkSeq={}, throughSeq={}, audioSamples={}, objectCount={}",
            sessionId,
            seal,
            finalChunkSeq,
            throughSeq,
            audioSamples,
            objects.size,
        )
        if (note.meetingStatus == MeetingStatus.ENDED && (wasUnsealed || firstRetainedAudio)) {
            eventPublisher.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
        }
    }

    @Transactional
    fun resealClosed(sessionId: String, fromSeq: Int, toSeq: Int) {
        if (sessionRepository.isActive(sessionId)) return
        val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId) ?: return
        val noteId = session.noteId
        if (!session.status.isTerminal()) return
        val sealedSamples = session.audioSamples ?: return usageClose.close(session)
        val (audioSamples, objectSpan) =
            AudioObject.measure(audioObjectRepository.findAllBySessionId(sessionId), session.captureOriginSamples)
        val captureSpan = maxOf(audioSamples, objectSpan, session.captureSpanSamples ?: 0)
        if (audioSamples == sealedSamples && captureSpan == session.captureSpanSamples) return
        session.recordAudio(audioSamples, captureSpan)
        sessionRepository.save(session)
        recordingUsage.settle(sessionId, audioSamples)
        if (audioSamples > 0) note.markAudioRetained()
        noteWriter.save(note)
        log.info(
            "닫힌 세션의 늦은 오디오 봉인 추가 완료: sessionId={}, noteId={}, fromSeq={}, toSeq={}, " +
                "audioSamples={}, previousAudioSamples={}, captureSpanSamples={}, meetingStatus={}",
            sessionId,
            noteId,
            fromSeq,
            toSeq,
            audioSamples,
            sealedSamples,
            captureSpan,
            note.meetingStatus,
        )
        if (note.meetingStatus == MeetingStatus.ENDED) {
            eventPublisher.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
        }
    }

    @Transactional
    fun complete(sessionId: String, epoch: Int): CompleteResult {
        val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) {
            return CompleteResult.ALREADY_CLOSED
        }
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        if (session.ownerEpoch != epoch) return CompleteResult.SUPERSEDED
        val completedAt = clock.instant()
        session.complete(completedAt)
        sessionRepository.save(session)
        usageClose.close(session)
        note.pauseMeeting()
        noteWriter.save(note)
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(
                session.noteId,
                requireNotNull(session.id),
                note.meetingStatus,
                note.displayStartedAt,
                session.recordedDurationMsAt(completedAt),
                activeSessionStartedAt = null,
            ),
        )
        return CompleteResult.COMPLETED
    }

    @Transactional
    fun fixCaptureOrigin(sessionId: String, candidate: Long): Long =
        sessionRepository.fixCaptureOrigin(sessionId, candidate) ?: throw TranscriptionSessionNotFoundException()

    @Transactional(readOnly = true)
    fun closedReason(sessionId: String): TranscriptionSessionEndReason? =
        sessionRepository.findById(sessionId)?.endReason

    @Transactional
    fun interrupt(sessionId: String, reason: TranscriptionSessionEndReason, epoch: Int? = null): Boolean {
        val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId) ?: return false
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) return false
        if (epoch != null && session.ownerEpoch != epoch) return false
        if (session.status == TranscriptionSessionStatus.READY ||
            session.status == TranscriptionSessionStatus.ACTIVE
        ) {
            val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
            val interruptedAt = clock.instant()
            session.interrupt(reason, interruptedAt)
            sessionRepository.save(session)
            usageClose.close(session)
            note.pauseMeeting()
            noteWriter.save(note)
            if (wasActive) {
                eventPublisher.publishEvent(
                    NoteRecordingStoppedEvent(
                        session.noteId,
                        requireNotNull(session.id),
                        note.meetingStatus,
                        note.displayStartedAt,
                        session.recordedDurationMsAt(interruptedAt),
                        activeSessionStartedAt = null,
                    ),
                )
                productEvent(
                    ProductEventName.RECORDING_INTERRUPTED,
                    session.noteId,
                    session.startedByUserId,
                    mapOf("reason" to reason.name.lowercase()),
                )
            }
            return true
        }
        return false
    }
}
