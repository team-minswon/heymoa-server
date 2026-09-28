package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionMetrics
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
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 세션에 부착한다. READY 면 활성화하고, ACTIVE 면 **에포크를 올려 옛 부착을 밀어낸다** — 옛 주인이
     * 살았든 죽었든 즉시다. 다른 기기가 리스를 쥐고 있을 때만 거절한다.
     *
     * 잠그는 순서는 다른 경로와 같은 `회의 → 세션` 이다.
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
        )
    }

    /**
     * 적힌 원점. 없으면 APP-693 전 서버가 연 세션일 수 있어 남은 첫 오브젝트로 유도하고 **그 값을 적는다** — 그 뒤 첫 조각이
     * 늦게 S3 에 들어와도 합본이 원점을 옮기지 않는다. 세션을 잠근 채라 겨룰 쓰기가 없다.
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
            session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
            note.pauseMeeting()
            // `noRollbackFor` 라 이 상태 변경은 커밋된다. 같은 노트를 보는 다른 사람들도 알아야 한다.
            eventPublisher.publishEvent(
                NoteRecordingStoppedEvent(
                    noteId,
                    sessionId,
                    note.meetingStatus,
                    note.meetingStartedAt,
                    session.recordedDurationMsAt(now),
                    activeSessionStartedAt = null,
                ),
            )
            throw TranscriptionSessionNotActiveException()
        }
        // 앞선 세션들의 길이 합이 이 세션의 회의 축 원점이다. 여기서 확정해 두면 이 세션이
        // 저장하는 모든 발화가 같은 원점을 쓴다.
        session.activate(
            now,
            sessionRepository.sumEndedDurationMs(noteId),
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )
        if (note.meetingStartedAt == null) {
            note.markMeetingStartedAt(sessionRepository.findEarliestStartedAt(noteId) ?: now)
        }
        eventPublisher.publishEvent(
            NoteRecordingStartedEvent(
                noteId,
                sessionId,
                note.meetingStatus,
                note.meetingStartedAt,
                // 이 세션은 방금 열렸다 — 길이는 앞선 세션들의 합 그대로다.
                session.noteOffsetMs ?: 0,
                now,
            ),
        )
    }

    /**
     * 이 세션의 오디오를 보내는 기기의 주인만 그 스트림을 연결하고 활성화한다.
     *
     * **근거가 세션으로 옮겨왔다.** 전에는 노트의 회의 시작자를 봤는데, 그 한 컬럼이 마이크
     * 소유·재개 권한·회의록 관리를 한꺼번에 뜻해서 「회의를 끝낼 사람이 없다」가 됐다.
     * 남의 마이크를 못 끄는 것만이 진짜 제약이고, 그것은 세션에 적혀 있어야 한다.
     *
     * **소유자가 null 이면 막지 않는다.** 배포 창에서 구 버전 인스턴스가 만든 세션이 그렇다 —
     * 컬럼은 이미 있는데 그 코드는 안 채운다. 막으면 **그 창에 시작한 녹음이 전부 연결에
     * 실패한다.** 노트 멤버 검사는 이미 위에서 지났으므로, 그 창의 세션은 예전과 같은 수준의
     * 보호(= 멤버면 연결)를 받는다. READY 는 분 단위로 만료하니 창이 닫히면 같이 사라진다.
     */
    private fun requireSessionOwner(session: TranscriptionSession, userId: String) {
        val owner = session.startedByUserId ?: return
        if (owner != userId) {
            throw NotSessionOwnerException()
        }
    }

    /**
     * 부착이 5초마다 부른다. 잠그지 않고 **이 에포크가 주인인 ACTIVE 행만** 민다 — 엔티티를 읽어 쓰면
     * 그 사이 닫힌 세션을 되살린다. 못 밀었으면 왜 못 밀었는지를 가른다.
     */
    @Transactional
    fun renewLease(sessionId: String, epoch: Int): LeaseState {
        val now = clock.instant()
        if (sessionRepository.renewLease(sessionId, epoch, now, now.plus(TranscriptionSession.LEASE_TTL))) {
            return LeaseState.HELD
        }
        return if (sessionRepository.isActive(sessionId)) LeaseState.SUPERSEDED else LeaseState.CLOSED
    }

    /**
     * 세션의 소리 길이와 **봉인 도장**을 굳힌다 (APP-416·417). **종료 직전에** 부른다.
     *
     * 소리 길이는 **행에서 센다.** 한 세션에 부착이 여럿일 수 있어 스트림 하나의 셈으로는 모자란다.
     * [captureSpanHint] 는 부르는 부착이 받은 캡처 길이다 — 적재가 꺼졌거나 행이 늦을 때 길이를 지킨다.
     * 행과 [durableThroughSeq](부르는 부착이 확인한 저장 끝)로 센 **빈칸 없이 이어진 끝**이 브라우저가 말한
     * [finalChunkSeq] 에 닿았으면 `COMPLETE` 다. 받은 최대로 세면 빈칸을 건넌다.
     *
     * 상태를 안 바꾼다 — 종료는 [complete]·[interrupt] 가 한다. 이미 끝난 세션이면 길이만 적는다. [epoch] 를 주면 그 부착이
     * 아직 주인일 때만 봉인한다.
     */
    @Transactional
    fun sealAudio(
        sessionId: String,
        finalChunkSeq: Int?,
        durableThroughSeq: Int,
        captureSpanHint: Long,
        epoch: Int? = null,
        receivedSpanSamples: Long = captureSpanHint,
    ) {
        // **잠그는 순서는 `회의 → 세션` 이다.** 반대로 잡으면 워치독·복구와 엇갈린다. **id 만 읽는다** —
        // 엔티티를 실으면 잠근 뒤 재조회가 그 스냅샷을 돌려줘 그 사이 닫힌 세션을 옛 상태로 덮는다.
        val noteId = sessionRepository.findNoteIdById(sessionId) ?: return
        val note = noteRepository.findByIdForUpdate(noteId) ?: return
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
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
        if (wasUnsealed) {
            val lost =
                AudioObject.missingSamples(
                    objects,
                    session.captureOriginSamples,
                    receivedSpanSamples,
                    durableThroughSeq,
                )
            metrics.sessionSealed(seal, MeetingAxis.msOf(lost))
        }
        if (finalChunkSeq != null) session.recordFinalChunkSeq(finalChunkSeq)
        // 소리가 하나라도 남았으면 노트에 표시한다. 이 값이 false 면 PRO-32 가 조립할 것이 없다.
        if (audioSamples > 0) note.markAudioRetained()
        note.seal(seal)
        // TRUNCATED 는 stop 까지 다 받지 못했다는 뜻이다. 되돌릴 수 있는 이상이라 WARN 으로 올린다 (D-17)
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
     * 주인을 안 본다. 닫힌 세션에는 새 부착이 못 붙으므로 에포크로 가릴 경쟁이 없다. 아직 봉인 전이면 할 일이 없다 —
     * 스트림의 봉인이나 정산이 그때 센다. 앞당기면 분석이 스트림의 마지막 소리를 안 기다린다.
     */
    @Transactional
    fun resealClosed(sessionId: String, fromSeq: Int, toSeq: Int) {
        // 열린 세션의 행이 거의 전부라 잠그기 전에 거른다
        if (sessionRepository.isActive(sessionId)) return
        val noteId = sessionRepository.findNoteIdById(sessionId) ?: return
        val note = noteRepository.findByIdForUpdate(noteId) ?: return
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        val sealedSamples = session.audioSamples ?: return
        if (!session.status.isTerminal()) return
        val (audioSamples, objectSpan) =
            AudioObject.measure(audioObjectRepository.findAllBySessionId(sessionId), session.captureOriginSamples)
        val captureSpan = maxOf(audioSamples, objectSpan, session.captureSpanSamples ?: 0)
        if (audioSamples == sealedSamples && captureSpan == session.captureSpanSamples) return
        session.recordAudio(audioSamples, captureSpan)
        if (audioSamples > 0) note.markAudioRetained()
        log.info(
            "닫힌 세션에 늦게 들어온 소리를 봉인에 더합니다: sessionId={}, noteId={}, fromSeq={}, toSeq={}, " +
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
     * [epoch] 의 부착이 아직 주인일 때만 완료한다. 아니면 false — 더 새 부착이 있고, 그쪽이 못 올린 소리를 두고
     * 끝내면 안 된다. 이미 끝난 세션이면 할 일이 없으니 true 다.
     */
    @Transactional
    fun complete(sessionId: String, epoch: Int): Boolean {
        val noteId = sessionRepository.findNoteIdById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteRepository.findByIdForUpdate(noteId)
            ?: throw TranscriptionSessionNotFoundException()
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) {
            return true
        }
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        if (session.ownerEpoch != epoch) return false
        val completedAt = clock.instant()
        session.complete(completedAt)
        sessionRepository.deleteHandoverAlive(sessionId)
        note.pauseMeeting()
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(
                session.noteId,
                requireNotNull(session.id),
                note.meetingStatus,
                note.meetingStartedAt,
                session.recordedDurationMsAt(completedAt),
                // 방금 닫았다 — 열린 세션이 없다.
                activeSessionStartedAt = null,
            ),
        )
        return true
    }

    /**
     * 세션의 캡처 원점을 한 번만 적는다(APP-693). 이미 적혀 있으면 [candidate] 를 버리고 적힌 값을 돌려준다 — 부르는 쪽은
     * 돌려받은 값으로 센다. 부착 여럿·다른 서버가 겨뤄도 원점은 하나다.
     */
    @Transactional
    fun fixCaptureOrigin(sessionId: String, candidate: Long): Long =
        sessionRepository.fixCaptureOrigin(sessionId, candidate) ?: throw TranscriptionSessionNotFoundException()

    /**
     * 두 스트림 겹치기(APP-728). 드레인하는 옛 부착이 reattach 를 보내기 전에 연다. 이 [epoch] 가 아직 주인일 때만 열린다 —
     * 다음 에포크로 붙는 새 부착이 이것을 보고 옛 스트림이 자를 때까지 확정을 든다.
     */
    @Transactional
    fun openHandover(sessionId: String, epoch: Int): Boolean = sessionRepository.openHandover(sessionId, epoch)

    /** 옛 스트림이 [cutMs](회의 축)에서 잘랐고 그때까지 낸 끝 글자가 [tail] 이다. */
    @Transactional
    fun closeHandover(sessionId: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean =
        sessionRepository.closeHandover(sessionId, fromEpoch, cutMs, tail.takeLast(HANDOVER_TAIL_CHARS), atEnd)

    /** [fromEpoch] 가 연 넘기기의 이음매. 아직 안 잘랐으면 null. */
    @Transactional(readOnly = true)
    fun handoverCut(sessionId: String, fromEpoch: Int): HandoverCut? {
        val session = sessionRepository.findById(sessionId)?.takeIf { it.handoverFromEpoch == fromEpoch } ?: return null
        val cutMs = session.handoverCutMs ?: return null
        return HandoverCut(cutMs, session.handoverTail.orEmpty(), session.handoverCutAtEnd == true)
    }

    /** [fromEpoch] 의 넘기기를 넘겨받은 새 스트림이 들은 끝(회의 축). 아직 안 알렸거나 지금 주인이 안 넘겨받았으면 null. */
    @Transactional(readOnly = true)
    fun handoverHeard(sessionId: String, fromEpoch: Int): Long? = sessionRepository.findById(sessionId)
        ?.takeIf { it.handoverFromEpoch == fromEpoch && it.acceptedHandover() }
        ?.handoverHeardMs

    /** 지금 주인이 [fromEpoch] 의 넘기기를 넘겨받았다고 적었다. 겹치기를 모르는 서버가 붙었으면 false. */
    @Transactional(readOnly = true)
    fun handoverAccepted(sessionId: String, fromEpoch: Int): Boolean =
        sessionRepository.findById(sessionId)?.let { it.handoverFromEpoch == fromEpoch && it.acceptedHandover() } ==
            true

    @Transactional
    fun recordHandoverHeard(sessionId: String, fromEpoch: Int, epoch: Int, heardMs: Long) =
        sessionRepository.recordHandoverHeard(sessionId, fromEpoch, epoch, heardMs)

    /** 겹치는 동안 옛 부착이 살아 있다고 적는다. 새 부착은 이것이 멎으면 옛 서버가 자른 자리를 기다리지 않는다. */
    @Transactional
    fun markHandoverAlive(sessionId: String, fromEpoch: Int) = sessionRepository.markHandoverAlive(sessionId, fromEpoch)

    /** [fromEpoch] 의 옛 부착이 살아 있다고 마지막으로 적은 뒤 지난 ms. 잘랐거나 거뒀거나 적은 적이 없으면 null. */
    @Transactional(readOnly = true)
    fun handoverFromStalledMs(sessionId: String, fromEpoch: Int): Long? =
        sessionRepository.findHandoverFromStalledMs(sessionId, fromEpoch)

    /** 넘기기를 마친 옛 부착이 살아 있다고 적기를 그친 뒤 부른다. 아직 열린 넘기기의 행은 남긴다 — 새 부착이 옛 서버가 멎었는지 잰다. */
    @Transactional
    fun clearHandoverAlive(sessionId: String) = sessionRepository.clearHandoverAlive(sessionId)

    @Transactional
    fun abandonHandover(sessionId: String, fromEpoch: Int) = sessionRepository.abandonHandover(sessionId, fromEpoch)

    /**
     * 옛 스트림이 끝내 자른 자리를 안 남겼을 때 대신 쓰는 이음매 — 이 세션에서 가장 늦게 끝난 발화의 끝과 글자. 넘겨받는 부착은
     * 아직 아무것도 안 냈으므로 옛 부착들이 낸 것이다. 저장된 발화의 끝은 발화 끝이다 — 발화 가운데서 자른 것으로 보면 그 뒤로
     * 밀려 찍힌 옛 끝 발화를 새 말로 보고 한 번 더 남긴다.
     */
    @Transactional(readOnly = true)
    fun lastTranscribed(sessionId: String, untilMs: Long?): HandoverCut? =
        segmentRepository.findLatest(sessionId, untilMs)?.let { HandoverCut(it.endedAtMs, it.text, atEnd = true) }

    /** 닫힌 세션의 종료 사유. 부착이 접힐 때 왜 접히는지 화면과 지표에 말하려고 읽는다. */
    @Transactional(readOnly = true)
    fun closedReason(sessionId: String): TranscriptionSessionEndReason? =
        sessionRepository.findById(sessionId)?.endReason

    /** [epoch] 를 주면 그 부착이 아직 주인일 때만 끊는다 — 밀려난 부착이 새 부착의 녹음을 끊지 않게. */
    @Transactional
    fun interrupt(sessionId: String, reason: TranscriptionSessionEndReason, epoch: Int? = null) {
        val noteId = sessionRepository.findNoteIdById(sessionId) ?: return
        val note = noteRepository.findByIdForUpdate(noteId) ?: return
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) return
        if (epoch != null && session.ownerEpoch != epoch) return
        if (session.status == TranscriptionSessionStatus.READY ||
            session.status == TranscriptionSessionStatus.ACTIVE
        ) {
            val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
            val interruptedAt = clock.instant()
            session.interrupt(reason, interruptedAt)
            sessionRepository.deleteHandoverAlive(sessionId)
            note.pauseMeeting()
            if (wasActive) {
                eventPublisher.publishEvent(
                    NoteRecordingStoppedEvent(
                        session.noteId,
                        requireNotNull(session.id),
                        note.meetingStatus,
                        note.meetingStartedAt,
                        session.recordedDurationMsAt(interruptedAt),
                        activeSessionStartedAt = null,
                    ),
                )
            }
        }
    }

    private companion object {
        /** `handover_tail` 열 길이. 이음매는 끝 12자만 본다. */
        const val HANDOVER_TAIL_CHARS = 64
    }
}
