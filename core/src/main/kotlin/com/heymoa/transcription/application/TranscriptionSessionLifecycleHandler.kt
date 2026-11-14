package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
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
    private val audioObjectRepository: AudioObjectRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val metrics: TranscriptionMetrics,
    private val productEvent: RecordNoteProductEventHandler,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val recordingUsage: RecordingUsagePort,
    private val usageClose: RecordingUsageCloseHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 세션에 부착한다. READY 면 활성화하고, ACTIVE 면 에포크를 올려 옛 부착을 밀어낸다 — 옛 주인이
     * 살았든 죽었든 즉시다. 다른 기기가 리스를 쥐고 있을 때만 거절한다.
     *
     * 잠그는 순서는 [lockNoteThenSession] 과 같다. 회의를 잠그며 멤버인지도 본다.
     */
    @Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
    fun attach(userId: String, sessionId: String, clientInstanceId: String?): AttachedTranscriptionSession {
        val noteId = sessionRepository.findNoteIdById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        requireSessionOwner(session, userId)
        // 끊긴 사이 남이 회의를 끝냈다. 닫힌 세션과 가른다 — 화면이 「회의가 끝나 남은 소리를 못 올렸어요」를 말한다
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
        session.attach(clientInstanceId, now)
        // 모델은 변경 감지로 저장되지 않는다. 아래 조건부 UPDATE(넘겨받기) 전에 에포크·리스를 먼저 쓴다
        sessionRepository.save(session)
        // 안 자른 넘기기는 에포크가 둘 올라도(넘겨받는 중 또 다시 붙음) 넘겨받는다. 넘겨받았다고 적는다 — 겹치기를 모르는 서버는 안
        // 적어 옛 스트림이 겹치지 않고 끝낸다. 옛 스트림은 새 주인이 따라올 때까지 안 자르므로 옛 주인이 적은 들은 끝은 지운다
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

    /**
     * 적힌 원점. 없으면(원점을 적기 전에 시작한 세션, 원점 저장에 실패한 세션) 남은 첫 오브젝트로 유도하고 그 값을 적는다 —
     * 그 뒤 첫 조각이 늦게 S3 에 들어와도 합본이 원점을 옮기지 않는다. 세션을 잠근 채라 겨룰 쓰기가 없다.
     */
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
            // `noRollbackFor` 라 닫은 것이 커밋된다 — 저장과 알림을 던지기 전에 끝낸다
            interruptHandler.expireReady(note, session, now)
            throw TranscriptionSessionNotActiveException()
        }
        // 끝난 세션들이 회의 축에서 끝난 자리가 이 세션의 원점이다. 여기서 확정해 두면 이 세션이
        // 저장하는 모든 발화가 같은 원점을 쓴다.
        session.activate(
            now,
            originAtActivation(noteId),
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )
        // 아래 `findEarliestStartedAt` 가 이 세션의 시작 시각을 보도록 먼저 쓴다(전에는 JPQL 자동 flush 가 했다)
        sessionRepository.save(session)
        if (note.meetingStartedAt == null) {
            note.markMeetingStartedAt(sessionRepository.findEarliestStartedAt(noteId) ?: now)
            noteRepository.save(note)
        }
        eventPublisher.publishEvent(
            NoteRecordingStartedEvent(
                noteId,
                sessionId,
                note.meetingStatus,
                note.displayStartedAt,
                // 이 세션은 방금 열렸다 — 길이는 원점 그대로다.
                session.noteOffsetMs ?: 0,
                now,
            ),
        )
    }

    /**
     * 끝난 세션들의 회의 축 끝([MeetingAxis.lengthMs]). 원점은 여기서 한 번 굳어 나중에 못 고친다.
     *
     * 봉인 전에 끝난 세션은 벽시계 대신 남은 오브젝트의 캡처 끝까지로 잰다 — 벽시계로 굳히면 나중에 봉인돼 길이가 캡처
     * 길이로 줄어도 이 원점은 그대로라, 그 차이가 어떤 공백도 덮지 않는 무음으로 축에 남는다. 오브젝트가 없으면 벽시계다.
     */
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

    /**
     * 이 세션의 오디오를 보내는 기기의 주인만 그 스트림을 연결하고 활성화한다. 남의 마이크를 못 끄는 것이 제약이라 노트가
     * 아니라 세션에 적힌 주인을 본다.
     *
     * 소유자가 null 이면 막지 않는다. 소유자를 안 채우는 옛 인스턴스와 섞여 도는 배포 창의 세션이 그렇다 — 막으면 그 창에
     * 시작한 녹음이 전부 연결에 실패한다. 노트 멤버 검사는 이미 지났으므로 멤버면 연결된다.
     */
    private fun requireSessionOwner(session: TranscriptionSession, userId: String) {
        val owner = session.startedByUserId ?: return
        if (owner != userId) {
            throw NotSessionOwnerException()
        }
    }

    /**
     * 부착이 5초마다 부른다. 잠그지 않고 이 에포크가 주인인 ACTIVE 행만 민다 — 엔티티를 읽어 쓰면
     * 그 사이 닫힌 세션을 되살린다. 못 밀었으면 왜 못 밀었는지를 가른다.
     */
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

    /**
     * 세션의 소리 길이와 봉인 도장을 굳힌다. 종료 직전에 부른다.
     *
     * 소리 길이는 행에서 센다. 한 세션에 부착이 여럿일 수 있어 스트림 하나의 셈으로는 모자란다.
     * [captureSpanHint] 는 부르는 부착이 받은 캡처 길이다 — 적재가 꺼졌거나 행이 늦을 때 길이를 지킨다.
     * 행과 [durableThroughSeq](부르는 부착이 확인한 저장 끝)로 센 빈칸 없이 이어진 끝이 브라우저가 말한
     * [finalChunkSeq] 에 닿았으면 `COMPLETE` 다. 받은 최대로 세면 빈칸을 건넌다.
     *
     * 상태를 안 바꾼다 — 종료는 [complete]·[interrupt] 가 한다. 이미 끝난 세션이면 길이만 적는다. [epoch] 를 주면 그 부착이
     * 아직 주인일 때만 봉인한다. [cause] 는 부르는 쪽이 아는 까닭이다 — stop 이면 [SealCause.STOPPED] 를 주고, 판정이
     * TRUNCATED 면 [SealCause.STOP_INCOMPLETE] 로 센다.
     */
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
        // 주인 확인과 봉인을 같은 잠금 아래에서 한다. 밀려난 부착이 찍은 TRUNCATED 는 새 부착의 정상 stop 이 되돌리지 않는다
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
        // 위의 epoch 검사 뒤라 밀려난 부착은 여기 오지 않는다. 절댓값이라 같은 값 재호출은 사용량을 바꾸지 않는다.
        // 봉인은 닫기 전에 온다. 완료가 밀려나 재부착으로 이어 녹음하면 닫힐 때 다시 재어 늘어난 만큼만 센다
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
        // 소리가 하나라도 남았으면 노트에 표시한다. 이 값이 false 면 화자 분리가 조립할 것이 없다
        if (audioSamples > 0) note.markAudioRetained()
        note.seal(seal)
        // 아래 종료 이벤트의 동기 소비자가 같은 트랜잭션에서 이 값을 읽는다
        noteRepository.save(note)
        // TRUNCATED 는 stop 까지 다 받지 못했다는 뜻이다. 되돌릴 수 있는 이상이라 WARN 으로 올린다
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

    /**
     * 봉인된 뒤 닫힌 세션에 행이 들어왔다([fromSeq]..[toSeq]). 길이를 행에서 다시 센다 — detach·드레인·flush 꼬리·
     * 행 재시도·S3 대조가 모두 봉인 없이 행만 남기는 길이다. 판정(COMPLETE·TRUNCATED)은 안 바꾼다. 늦은 행은 소리를
     * 더할 뿐이고, 브라우저가 stop 을 끝까지 보냈는지는 이 행이 말하지 않는다.
     *
     * 주인을 안 본다. 닫힌 세션에는 새 부착이 못 붙으므로 에포크로 가릴 경쟁이 없다. 아직 봉인 전이면 봉인은 앞당기지 않는다 —
     * 스트림의 봉인이나 정산이 그때 센다. 앞당기면 분석이 스트림의 마지막 소리를 안 기다린다. 다만 봉인 없이 닫힌 세션(봉인이 실패한 채
     * 완료·중단된 세션)은 닫힘이 이미 사용량을 셌으므로, 늦은 행만큼 사용량만 다시 정산한다(봉인값·판정은 그대로).
     */
    @Transactional
    fun resealClosed(sessionId: String, fromSeq: Int, toSeq: Int) {
        // 열린 세션의 행이 거의 전부라 잠그기 전에 거른다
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
        noteRepository.save(note)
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

    /**
     * [epoch] 의 부착이 아직 주인일 때만 완료한다. 아니면 [CompleteResult.SUPERSEDED] — 더 새 부착이 있고, 그쪽이 못 올린
     * 소리를 두고 끝내면 안 된다. 이미 끝난 세션이면 할 일이 없으니 [CompleteResult.ALREADY_CLOSED] 다.
     */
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
        noteRepository.save(note)
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(
                session.noteId,
                requireNotNull(session.id),
                note.meetingStatus,
                note.displayStartedAt,
                session.recordedDurationMsAt(completedAt),
                // 방금 닫았다 — 열린 세션이 없다.
                activeSessionStartedAt = null,
            ),
        )
        return CompleteResult.COMPLETED
    }

    /**
     * 세션의 캡처 원점을 한 번만 적는다. 이미 적혀 있으면 [candidate] 를 버리고 적힌 값을 돌려준다 — 부르는 쪽은
     * 돌려받은 값으로 센다. 부착 여럿·다른 서버가 겨뤄도 원점은 하나다.
     */
    @Transactional
    fun fixCaptureOrigin(sessionId: String, candidate: Long): Long =
        sessionRepository.fixCaptureOrigin(sessionId, candidate) ?: throw TranscriptionSessionNotFoundException()

    /** 닫힌 세션의 종료 사유. 부착이 접힐 때 왜 접히는지 화면과 지표에 말하려고 읽는다. */
    @Transactional(readOnly = true)
    fun closedReason(sessionId: String): TranscriptionSessionEndReason? =
        sessionRepository.findById(sessionId)?.endReason

    /**
     * [epoch] 를 주면 그 부착이 아직 주인일 때만 끊는다 — 밀려난 부착이 새 부착의 녹음을 끊지 않게. 이번 호출이 세션을 끊었으면
     * true 다. 이미 닫혔으면 닫은 쪽이 중단을 셌으므로 부르는 쪽은 세지 않는다.
     */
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
            noteRepository.save(note)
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
                // 브라우저가 이미 떠난 뒤 서버가 끊은 녹음이라 web 이 못 센다(APP-1071)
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
