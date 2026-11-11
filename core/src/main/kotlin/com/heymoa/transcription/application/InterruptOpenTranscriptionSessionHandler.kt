package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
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

/** 호출자가 노트와 열린 세션을 이 순서로 잠근 트랜잭션에서 부른다. */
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
    private val recordingUsage: RecordingUsagePort,
) {
    /** ACTIVE만 봉인하고 알린다. READY에는 남은 오디오가 없다. */
    fun interrupt(
        note: Note,
        session: TranscriptionSession,
        reason: TranscriptionSessionEndReason,
        closedAt: Instant,
    ): Boolean {
        val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
        // 리스를 쥔 스트림은 곧 스스로 봉인하므로 기다린다. 버려졌거나 리스가 식은 세션(회의 종료가 끊긴 녹음을
        // 닫는 경우)은 봉인할 스트림이 없을 수 있다. 스트림이 늦게 돌아와 봉인하면 그 값이 덮는다
        val streamGone = reason == TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT || !session.leaseHeld(closedAt)
        val traffic = if (wasActive) metrics.trafficOf(note.projectId) else Traffic.USER
        if (wasActive && streamGone && session.audioSamples == null) {
            sealFromLeftovers(session, reason, traffic)
        }
        session.interrupt(reason, closedAt)
        // 봉인(`sealFromLeftovers`)과 중단을 한 번에 쓴다. 호출자(시작 서비스)가 곧 flush 해 열린 세션 유일 제약을 비운다
        sessionRepository.save(session)
        // 남은 것으로 봉인했으면(sealFromLeftovers) 그 값으로 정산하고, 아니면 예약만 푼다
        recordingUsage.onSessionClosed(session, note.projectId)
        note.pauseMeeting()
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        if (wasActive) {
            if (note.meetingStartedAt == null) {
                sessionRepository.findEarliestStartedAt(noteId)?.let(note::markMeetingStartedAt)
            }
            note.seal(RecordingSeal.TRUNCATED)
            // 닫은 쪽이 센다. 스트림이 사라졌으면 달리 셀 곳이 없고, 살아 있어 접는 부착은 세지 않는다
            metrics.sessionInterrupted(reason, Duration.between(session.startedAt ?: closedAt, closedAt), traffic)
            productEvent(
                ProductEventName.RECORDING_INTERRUPTED,
                noteId,
                session.startedByUserId,
                mapOf("reason" to reason.name.lowercase()),
            )
            // 스트림이 나중에 봉인하거나 이미 사라졌어도, 종료 소비자는 이 트랜잭션에서 값을 본다.
            if (audioObjectRepository.existsByNoteId(noteId)) note.markAudioRetained()
        }
        // 노트 모델은 변경 감지로 저장되지 않는다. 종료 이벤트를 발행하기 전에 쓴다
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

    /**
     * 만료된 READY 를 닫고 회의를 일시정지로 돌린다. 붙기 전이라 남은 소리는 없지만, 같은 노트를 보는 다른 기기는 녹음 중으로
     * 보고 있으므로 멈춘 것을 알린다. 만료 뒤 늦게 붙으려는 부착과 워치독이 이 한 길로 닫는다. 새 시작의 걷어 내기는 곧 새
     * 세션으로 회의를 다시 진행 중으로 돌리므로 알리지 않고 [interrupt] 를 바로 부른다.
     */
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
                // 붙지 않은 세션에는 길이가 없다(0). 회의의 누적 길이를 보내야 화면이 줄어든 길이로 보고 상태까지 버리지 않는다.
                // 노트 상세·종료 이벤트와 같은 계산이다
                noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs,
                activeSessionStartedAt = null,
            ),
        )
    }

    /**
     * 스트림이 봉인을 못 하고 죽었다 (SIGKILL·호스트 장애). 길이를 비워 두면 다음 세션의
     * 원점이 벽시계(시작 → 지금)로 떨어져, 죽은 뒤 이 워치독이나 다음 시작이 걷기까지의 1~2분이 소리 없이
     * 회의 축에 끼어든다.
     *
     * 남은 것으로 정한다. S3 에 올라간 소리는 마지막 flush 까지라 짧고, 발화는 그보다 뒤까지
     * 저장돼 있다 — 둘 중 긴 쪽이다. 발화가 다음 세션과 겹치지 않는 최소 길이다.
     */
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
        // 전사된 곳까지는 서버가 받은 소리다
        val lost = AudioObject.missingSamples(objects, session.captureOriginSamples, segmentSpan)
        metrics.sessionSealed(SealCause.closedBy(reason), MeetingAxis.msOf(lost), traffic)
    }
}
