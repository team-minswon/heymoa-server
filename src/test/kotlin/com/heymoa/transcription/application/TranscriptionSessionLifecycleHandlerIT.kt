package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.AudioObjectJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

@RecordApplicationEvents
class TranscriptionSessionLifecycleHandlerIT(
    private val handler: TranscriptionSessionLifecycleHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val audioObjectJpaRepository: AudioObjectJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val transactionManager: PlatformTransactionManager,
    private val getNoteTranscript: GetNoteTranscriptService,
    private val closeStale: CloseStaleTranscriptionSessionsService,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `리스 갱신은 주인이면 연장하고, 에포크가 바뀌면 SUPERSEDED, 닫혔으면 CLOSED 를 답한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, attachedEpochs = 2)
        val sessionId = requireNotNull(session.id)

        assertThat(handler.renewLease(sessionId, 2)).isEqualTo(LeaseState.HELD)
        assertThat(findSession(session).leaseUntil).isAfter(clock.instant().plusSeconds(10))
        assertThat(handler.renewLease(sessionId, 1)).isEqualTo(LeaseState.SUPERSEDED)

        session.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        sessionJpaRepository.saveAndFlush(session)

        assertThat(handler.renewLease(sessionId, 2)).isEqualTo(LeaseState.CLOSED)
    }

    // APP-728 두 스트림 겹치기. 옛 서버가 넘기기를 열면 새 부착이 그걸 알고, 옛 서버가 자른 자리를 새 부착이 읽는다
    @Test
    fun `주인만 넘기기를 열고, 다음 부착이 넘겨받으며, 옛 부착이 적은 이음매를 그 에포크로만 읽는다`() {
        val fixture = saveStartedFixture()
        val userId = requireNotNull(fixture.user.id)
        val session = saveActiveSession(fixture.note, ownerId = userId, attachedEpochs = 2)
        val sessionId = requireNotNull(session.id)

        assertThat(handler.openHandover(sessionId, 1)).isFalse()
        assertThat(handler.openHandover(sessionId, 2)).isTrue()
        assertThat(handler.handoverCut(sessionId, 2)).isNull()

        val attached = handler.attach(userId, sessionId, null)
        handler.closeHandover(sessionId, 2, cutMs = 45_600, tail = "보입니다.", atEnd = true)

        assertThat(attached.epoch).isEqualTo(3)
        assertThat(attached.handoverFromEpoch).isEqualTo(2)
        assertThat(handler.handoverCut(sessionId, 2)).isEqualTo(HandoverCut(45_600, "보입니다.", atEnd = true))
        assertThat(handler.handoverCut(sessionId, 1)).isNull()
        assertThat(handler.attach(userId, sessionId, null).handoverFromEpoch).isNull()
    }

    @Test
    fun `옛 부착이 살아 있다고 적은 뒤 지난 시간은 DB 시각으로 재고, 적기 전이거나 자르거나 거두면 안 읽힌다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, attachedEpochs = 1)
        val sessionId = requireNotNull(session.id)
        assertThat(handler.handoverFromStalledMs(sessionId, 1)).isNull()

        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        assertThat(handler.handoverFromStalledMs(sessionId, 1)).isNull()
        handler.markHandoverAlive(sessionId, 1)
        Thread.sleep(300)
        assertThat(handler.handoverFromStalledMs(sessionId, 1)).isGreaterThanOrEqualTo(250L)
        handler.markHandoverAlive(sessionId, 1)
        assertThat(handler.handoverFromStalledMs(sessionId, 1)).isBetween(0L, 200L)
        assertThat(handler.handoverFromStalledMs(sessionId, 2)).isNull()

        handler.closeHandover(sessionId, 1, cutMs = 1_000, tail = "네", atEnd = true)
        assertThat(handler.handoverFromStalledMs(sessionId, 1)).isNull()

        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        handler.abandonHandover(sessionId, 1)
        assertThat(handler.handoverFromStalledMs(sessionId, 1)).isNull()
    }

    // APP-743. 지우지 않으면 넘김을 겪은 세션마다 한 줄이 영구히 남는다
    @Test
    fun `넘기기를 자르거나 거두거나 세션이 끝나면 살아 있음 행이 남지 않고, 안 자른 넘기기의 행은 남는다`() {
        val fixture = saveStartedFixture()
        val sessionId = requireNotNull(saveActiveSession(fixture.note, attachedEpochs = 1).id)

        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        handler.markHandoverAlive(sessionId, 1)
        handler.clearHandoverAlive(sessionId)
        assertThat(aliveRows(sessionId)).describedAs("안 자른 넘기기").isEqualTo(1)

        handler.closeHandover(sessionId, 1, cutMs = 1_000, tail = "네", atEnd = true)
        handler.clearHandoverAlive(sessionId)
        assertThat(aliveRows(sessionId)).describedAs("자른 뒤").isZero()

        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        handler.markHandoverAlive(sessionId, 1)
        handler.abandonHandover(sessionId, 1)
        assertThat(aliveRows(sessionId)).describedAs("거둔 뒤").isZero()

        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        handler.markHandoverAlive(sessionId, 1)
        handler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        assertThat(aliveRows(sessionId)).describedAs("끊겨 끝난 뒤").isZero()

        val next = saveActiveSession(fixture.note, attachedEpochs = 1)
        val nextId = requireNotNull(next.id)
        assertThat(handler.openHandover(nextId, 1)).isTrue()
        handler.markHandoverAlive(nextId, 1)
        handler.complete(nextId, 1)
        assertThat(aliveRows(nextId)).describedAs("완료한 뒤").isZero()
    }

    // codex 적대 리뷰(APP-728 옛 서버 죽음) P1·P2. 발화 저장이 세션 행을 잠근 동안 살아 있음이 그 뒤에 줄 서면, 새 부착이 산 옛 서버를
    // 죽은 것으로 보고 이음매를 거둔다
    @Test
    fun `발화 저장이 세션 행을 잠그고 있어도 옛 부착의 살아 있음은 줄 서지 않고 적힌다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, attachedEpochs = 1)
        val sessionId = requireNotNull(session.id)
        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        handler.markHandoverAlive(sessionId, 1)
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            org.springframework.transaction.support.TransactionTemplate(transactionManager).execute {
                sessionJpaRepository.findByIdForUpdate(sessionId)
                Thread.sleep(400)
                pool.submit { handler.markHandoverAlive(sessionId, 1) }.get(1, java.util.concurrent.TimeUnit.SECONDS)
                val stalled = pool.submit<Long?> { handler.handoverFromStalledMs(sessionId, 1) }
                    .get(1, java.util.concurrent.TimeUnit.SECONDS)
                assertThat(stalled).isBetween(0L, 200L)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    // codex 적대 리뷰(gpt-6-sol) P1. 대신 쓰는 이음매는 저장된 발화의 끝이다. 발화 가운데서 자른 것으로 보면 그 뒤로 밀려 찍힌 옛 끝
    // 발화를 새 말로 보고 한 번 더 남긴다
    @Test
    fun `옛 스트림이 자른 자리를 끝내 모를 때 대신 쓰는 이음매는 든 말 앞에 끝난 가장 늦은 발화의 끝이다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, attachedEpochs = 2)
        val sessionId = requireNotNull(session.id)
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, session.noteId, 1, "알겠습니다", 1_000, 2_000))
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, session.noteId, 2, "네", 2_500, 2_700))
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, session.noteId, 3, "다음 말", 9_000, 9_500))

        assertThat(handler.lastTranscribed(sessionId, 5_000)).isEqualTo(HandoverCut(2_700, "네", atEnd = true))
    }

    // 넘겨받는 중 브라우저가 또 붙으면(에포크 둘 오름) 새 부착도 아직 안 자른 넘기기를 넘겨받는다. 들은 끝은 지금 주인만 적는다
    @Test
    fun `안 자른 넘기기는 다음 부착들이 넘겨받고, 들은 끝은 지금 주인만 적고 주인이 바뀌면 지우며, 거두면 더는 안 넘겨받는다`() {
        val fixture = saveStartedFixture()
        val userId = requireNotNull(fixture.user.id)
        val session = saveActiveSession(fixture.note, ownerId = userId, attachedEpochs = 1)
        val sessionId = requireNotNull(session.id)
        assertThat(handler.openHandover(sessionId, 1)).isTrue()

        val second = handler.attach(userId, sessionId, null)
        handler.recordHandoverHeard(sessionId, 1, second.epoch, 5_000)
        assertThat(handler.handoverHeard(sessionId, 1)).isEqualTo(5_000)

        // 옛 주인이 적은 들은 끝으로 자르면 새 주인이 아무것도 안 들었어도 자른다(codex 적대 리뷰 APP-728 3회차 P2)
        val third = handler.attach(userId, sessionId, null)
        assertThat(handler.handoverHeard(sessionId, 1)).isNull()
        handler.recordHandoverHeard(sessionId, 1, second.epoch, 6_000)
        assertThat(handler.handoverHeard(sessionId, 1)).isNull()
        handler.recordHandoverHeard(sessionId, 1, third.epoch, 7_000)
        assertThat(handler.handoverHeard(sessionId, 1)).isEqualTo(7_000)

        handler.abandonHandover(sessionId, 1)

        assertThat(second.handoverFromEpoch).isEqualTo(1)
        assertThat(third.handoverFromEpoch).isEqualTo(1)
        assertThat(handler.handoverHeard(sessionId, 1)).isNull()
        assertThat(handler.attach(userId, sessionId, null).handoverFromEpoch).isNull()
        assertThat(handler.openHandover(sessionId, 4)).isTrue()
        assertThat(handler.handoverHeard(sessionId, 4)).isNull()
    }

    // astra 적대 리뷰(APP-728 4회차) P2. 겹치기를 모르는 서버도 에포크를 올린다. 넘겨받았다는 표시는 겹치기를 아는 부착만 적는다
    @Test
    fun `넘겨받았다는 표시는 겹치기를 아는 부착만 적고, 모르는 서버가 주인이 되면 넘겨받지 않은 것이고 들은 끝도 안 읽힌다`() {
        val fixture = saveStartedFixture()
        val userId = requireNotNull(fixture.user.id)
        val session = saveActiveSession(fixture.note, ownerId = userId, attachedEpochs = 1)
        val sessionId = requireNotNull(session.id)
        assertThat(handler.openHandover(sessionId, 1)).isTrue()
        assertThat(handler.handoverAccepted(sessionId, 1)).isFalse()

        val second = handler.attach(userId, sessionId, null)
        handler.recordHandoverHeard(sessionId, 1, second.epoch, 5_000)
        assertThat(handler.handoverAccepted(sessionId, 1)).isTrue()

        val legacy = findSession(session)
        legacy.attach(null, clock.instant())
        sessionJpaRepository.saveAndFlush(legacy)

        assertThat(handler.handoverAccepted(sessionId, 1)).isFalse()
        assertThat(handler.handoverHeard(sessionId, 1)).isNull()
    }

    // codex 적대적 리뷰 2차 P2: 프로토콜 오류로 끝나는 옛 부착이 주인 확인 뒤 봉인까지 가는 사이 새 부착이 붙으면, 옛 부착이
    // 노트에 TRUNCATED 를 찍었다. 봉인이 되돌리지 않으므로 새 부착이 정상 stop 해도 남는다. 주인만 봉인한다
    @Test
    fun `봉인은 넘긴 에포크가 아직 주인일 때만 한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, attachedEpochs = 2)
        val sessionId = requireNotNull(session.id)

        handler.sealAudio(sessionId, finalChunkSeq = null, durableThroughSeq = 0, captureSpanHint = 16_000, epoch = 1)

        assertThat(findNote(fixture.note).recordingSeal).isNull()
        assertThat(findSession(session).audioSamples).isNull()

        handler.sealAudio(sessionId, finalChunkSeq = null, durableThroughSeq = 0, captureSpanHint = 16_000, epoch = 2)

        assertThat(findNote(fixture.note).recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
    }

    // 롤링 배포의 옛 서버 워치독은 `last_chunk_at` 만 본다. 안 밀면 새 서버의 정상 녹음을 60초 뒤 닫는다 (codex 적대적 리뷰 P1)
    @Test
    fun `리스를 밀 때 옛 서버 워치독이 보는 조각 시각도 같이 민다`() {
        val session = saveActiveSession(saveStartedFixture().note, attachedEpochs = 1)

        handler.renewLease(requireNotNull(session.id), 1)

        val renewed = findSession(session)
        assertThat(
            renewed.lastChunkAt,
        ).isEqualTo(requireNotNull(renewed.leaseUntil).minus(TranscriptionSession.LEASE_TTL))
    }

    @Test
    fun `READY 세션에 처음 붙으면 활성화하고 에포크 1 에 저장된 조각이 없음을 돌려준다`() {
        val fixture = saveStartedFixture()
        val session = saveReadySession(fixture)

        val attached = handler.attach(requireNotNull(fixture.user.id), requireNotNull(session.id), "tab-a")

        assertThat(attached.epoch).isEqualTo(1)
        assertThat(attached.durableThroughSeq).isEqualTo(-1)
        assertThat(attached.captureOriginSamples).isNull()
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    @Test
    fun `ACTIVE 세션에 다시 붙으면 에포크를 올리고 저장된 조각 끝과 캡처 원점을 돌려준다`() {
        val fixture = saveStartedFixture()
        val session = saveReadySession(fixture)
        val userId = requireNotNull(fixture.user.id)
        val sessionId = requireNotNull(session.id)
        handler.attach(userId, sessionId, "tab-a")
        listOf(0 to 49, 50 to 99).forEach { (first, last) ->
            audioObjectJpaRepository.saveAndFlush(
                AudioObject.create(
                    transcriptionSessionId = sessionId,
                    objectSeq = first,
                    s3Key = "notes/n/sessions/$sessionId/1-$first.pcm",
                    bytes = 160_000,
                    checksum = "c",
                    firstChunkSeq = first,
                    lastChunkSeq = last,
                    captureStartSamples = 48_000L + first * 1_600L,
                    epoch = 1,
                ),
            )
        }

        val attached = handler.attach(userId, sessionId, "tab-a")

        assertThat(attached.epoch).isEqualTo(2)
        assertThat(attached.durableThroughSeq).isEqualTo(99)
        assertThat(attached.captureOriginSamples).isEqualTo(48_000)
        assertThat(applicationEvents.stream(NoteRecordingStartedEvent::class.java)).hasSize(1)
    }

    // APP-693. 원점이 안 적힌 세션(PRO-51 전 서버가 연 것)에 붙으면 유도한 원점을 적는다. 그 뒤 첫 조각이 늦게 S3 에 들어와도
    // 합본과 다음 부착이 원점을 옮기지 않는다
    @Test
    fun `원점이 안 적힌 세션에 붙으면 남은 첫 오브젝트로 적고 그 뒤 더 앞 오브젝트가 와도 안 바뀐다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, requireNotNull(fixture.user.id), attachedEpochs = 1)
        val sessionId = requireNotNull(session.id)
        fun saveObject(first: Int) = audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = first,
                s3Key = "notes/n/sessions/$sessionId/1-$first.pcm",
                bytes = 3_200,
                checksum = "c",
                firstChunkSeq = first,
                lastChunkSeq = first,
                captureStartSamples = 48_000L + first * 1_600L,
                epoch = 1,
            ),
        )
        saveObject(20)

        val first = handler.attach(requireNotNull(fixture.user.id), sessionId, null)
        saveObject(0)
        val second = handler.attach(requireNotNull(fixture.user.id), sessionId, null)

        assertThat(first.captureOriginSamples).isEqualTo(80_000)
        assertThat(second.captureOriginSamples).isEqualTo(80_000)
        assertThat(findSession(session).captureOriginSamples).isEqualTo(80_000)
    }

    // 부착 둘이 다른 서버에서 같은 세션의 원점을 겨룬다. 진 쪽이 자기 값으로 세면 한 세션 안 발화가 두 축에 선다
    @Test
    fun `원점은 먼저 적은 값이 남고 뒤에 겨룬 쪽은 그 값을 돌려받는다`() {
        val session = saveActiveSession(saveStartedFixture().note, attachedEpochs = 2)
        val sessionId = requireNotNull(session.id)
        var lost: Long? = null

        commitBehind(
            transactionManager,
            held = { handler.fixCaptureOrigin(sessionId, 16_000) },
            blocked = { lost = handler.fixCaptureOrigin(sessionId, 8_000) },
        )

        assertThat(lost).isEqualTo(16_000)
        assertThat(findSession(session).captureOriginSamples).isEqualTo(16_000)
    }

    // 엔티티는 모든 열을 UPDATE 한다. 원점을 적기 전에 실은 세션을 저장하면 적힌 원점을 null 로 되돌린다
    @Test
    fun `원점을 적기 전에 실은 세션을 저장해도 적힌 원점을 덮지 않는다`() {
        val session = saveActiveSession(saveStartedFixture().note, attachedEpochs = 1)
        val sessionId = requireNotNull(session.id)

        handler.fixCaptureOrigin(sessionId, 16_000)
        session.recordFinalChunkSeq(3)
        sessionJpaRepository.saveAndFlush(session)

        assertThat(findSession(session).captureOriginSamples).isEqualTo(16_000)
        assertThat(findSession(session).finalChunkSeq).isEqualTo(3)
    }

    /** 조각이 거꾸로 도착해 뒤쪽 오브젝트가 먼저 남을 수 있다. 빈칸 뒤를 확정이라 하면 브라우저가 빈칸을 지운다. */
    @Test
    fun `저장된 조각 끝은 앞에서부터 빈칸 없이 이어진 곳까지다`() {
        val fixture = saveStartedFixture()
        val session = saveReadySession(fixture)
        val userId = requireNotNull(fixture.user.id)
        val sessionId = requireNotNull(session.id)
        handler.attach(userId, sessionId, "tab-a")
        listOf(0 to 49, 60 to 99).forEach { (first, last) ->
            audioObjectJpaRepository.saveAndFlush(
                AudioObject.create(
                    transcriptionSessionId = sessionId,
                    objectSeq = first,
                    s3Key = "notes/n/sessions/$sessionId/1-$first.pcm",
                    bytes = 3_200L * (last - first + 1),
                    checksum = "c",
                    firstChunkSeq = first,
                    lastChunkSeq = last,
                    captureStartSamples = 48_000L + first * 1_600L,
                    epoch = 1,
                ),
            )
        }

        val attached = handler.attach(userId, sessionId, "tab-a")

        assertThat(attached.durableThroughSeq).isEqualTo(49)
    }

    @Test
    fun `다시 붙으면 이 세션에 저장된 발화의 끝을 돌려주고, 없으면 null 이다`() {
        val fixture = saveStartedFixture()
        val session = saveReadySession(fixture)
        val userId = requireNotNull(fixture.user.id)
        val sessionId = requireNotNull(session.id)

        assertThat(handler.attach(userId, sessionId, "tab-a").transcribedThroughMs).isNull()

        listOf(0L to 1_000L, 1_000L to 32_900L).forEachIndexed { index, (start, end) ->
            segmentJpaRepository.saveAndFlush(
                TranscriptSegment.create(sessionId, session.noteId, index + 1L, "말", start, end),
            )
        }

        assertThat(handler.attach(userId, sessionId, "tab-a").transcribedThroughMs).isEqualTo(32_900)
    }

    @Test
    fun `다른 기기가 리스를 쥐고 있으면 붙지 못하고 에포크도 안 오른다`() {
        val fixture = saveStartedFixture()
        val session = saveReadySession(fixture)
        val userId = requireNotNull(fixture.user.id)
        handler.attach(userId, requireNotNull(session.id), "laptop")

        assertThatThrownBy { handler.attach(userId, requireNotNull(session.id), "phone") }
            .isInstanceOf(SessionHeldByAnotherDeviceException::class.java)
        assertThat(findSession(session).ownerEpoch).isEqualTo(1)
    }

    @Test
    fun `옛 서버가 시작한 세션 뒤 재개하면 최초 시각을 복구하고 이벤트에 누적 길이를 싣는다`() {
        val fixture = saveStartedFixture()
        val firstStartedAt = clock.instant().minusSeconds(20)
        val first = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also {
            it.activate(firstStartedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            it.complete(firstStartedAt.plusSeconds(10))
        }
        sessionJpaRepository.saveAndFlush(first)
        val persistedFirstStartedAt = sessionJpaRepository.findById(requireNotNull(first.id)).orElseThrow().startedAt
        val next = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ),
        )

        handler.attach(requireNotNull(fixture.user.id), requireNotNull(next.id), null)
        val started = applicationEvents.stream(NoteRecordingStartedEvent::class.java).findFirst().orElseThrow()
        assertThat(started.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        // 옛 서버가 만든 첫 세션에는 note.meetingStartedAt 이 없다. 재개 시 세션의 첫 시각을 복구한다.
        assertThat(started.meetingStartedAt).isEqualTo(persistedFirstStartedAt)
        assertThat(findNote(fixture.note).meetingStartedAt).isEqualTo(persistedFirstStartedAt)
        assertThat(started.activeSessionStartedAt).isNotNull()
        assertThat(started.recordedDurationMs).isEqualTo(10_000)

        handler.complete(requireNotNull(next.id), findSession(next).ownerEpoch)
        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).findFirst().orElseThrow()
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(stopped.meetingStartedAt).isEqualTo(started.meetingStartedAt)
        assertThat(stopped.activeSessionStartedAt).isNull()
        assertThat(stopped.recordedDurationMs).isGreaterThanOrEqualTo(10_000)
    }

    @Test
    fun `만료된 READY 활성화는 중지 이벤트를 발행한다`() {
        val fixture = saveStartedFixture()
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant(),
            ),
        )

        assertThatThrownBy { handler.attach(requireNotNull(fixture.user.id), requireNotNull(session.id), null) }
            .isInstanceOf(TranscriptionSessionNotActiveException::class.java)

        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).findFirst().orElseThrow()
        assertThat(stopped.transcriptionSessionId).isEqualTo(session.id)
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(stopped.activeSessionStartedAt).isNull()
    }

    // 회의가 끝나 거절된 것과 세션이 닫혀 거절된 것을 가른다. 화면이 할 말이 다르다
    @Test
    fun `이미 종료된 회의의 READY 세션은 활성화를 거부한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ),
        )

        assertThatThrownBy {
            handler.attach(requireNotNull(fixture.user.id), requireNotNull(session.id), null)
        }.isInstanceOf(MeetingAlreadyEndedException::class.java)

        val untouched = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(untouched.status).isEqualTo(TranscriptionSessionStatus.READY)
    }

    @Test
    fun `ACTIVE 세션을 완료하면 회의를 중지한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        handler.complete(requireNotNull(session.id), session.ownerEpoch)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    @Test
    fun `ACTIVE 세션을 중단하면 회의를 중지한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `만료된 READY 세션의 활성화를 거부하고 회의를 중지한다`() {
        val fixture = saveStartedFixture()
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant(),
            ),
        )

        assertThatThrownBy {
            handler.attach(requireNotNull(fixture.user.id), requireNotNull(session.id), null)
        }.isInstanceOf(TranscriptionSessionNotActiveException::class.java)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `끝난 세션의 늦은 완료 콜백은 재개한 회의를 중지하지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note).also {
            it.complete(clock.instant())
            sessionJpaRepository.saveAndFlush(it)
        }
        fixture.note.pauseMeeting()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        handler.complete(requireNotNull(session.id), session.ownerEpoch)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    @Test
    fun `종료된 회의의 늦은 중단 콜백은 세션과 회의를 변경하지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)
        fixture.note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)

        handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.INTERNAL_ERROR)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    /**
     * 회의 잠금에서 기다리는 동안 세션이 끝날 수 있다. 잠근 뒤 보는 세션이 **잠그기 전
     * 스냅샷**이면 이미 끝난 세션을 다시 끝내거나, 스냅샷의 옛 상태로 덮어 되살린다.
     */
    @Test
    fun `잠그기 전에 완료된 세션을 늦은 중단이 덮지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = { lockNoteThenSession(fixture.note, session).complete(clock.instant()) },
            blocked = {
                handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
            },
        )

        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findSession(session).endReason).isNull()
    }

    @Test
    fun `잠그기 전에 중단된 세션을 늦은 완료가 덮지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = {
                lockNoteThenSession(fixture.note, session)
                    .interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, clock.instant())
            },
            blocked = { handler.complete(requireNotNull(session.id), session.ownerEpoch) },
        )

        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `잠그기 전에 중단된 세션을 봉인이 되살리지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = {
                lockNoteThenSession(fixture.note, session)
                    .interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, clock.instant())
            },
            blocked = { handler.sealAudio(requireNotNull(session.id), 3, 3, 16_000) },
        )

        val sealed = findSession(session)
        assertThat(sealed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(sealed.captureSpanSamples).isEqualTo(16_000)
    }

    /** 리스 갱신은 잠그지 않고 조건부로 쓴다. 엔티티를 읽어 쓰면 그 사이 닫힌 세션을 되살린다. */
    @Test
    fun `중단 커밋 전에 시작한 리스 갱신이 닫힌 세션을 되살리지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note, attachedEpochs = 1)

        commitBehind(
            transactionManager,
            held = {
                lockNoteThenSession(fixture.note, session)
                    .interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, clock.instant())
            },
            blocked = { handler.renewLease(requireNotNull(session.id), 1) },
        )

        val closed = findSession(session)
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endedAt).isNotNull()
    }

    /**
     * D-25. 창을 넘겨 녹음이 멈추고 [다시 녹음]을 누르면 새 세션이다. 끊긴 동안은 멈춤이 아니라 잃은 시간이라
     * 회의 축에 남는다 — 안 남기면 끊긴 시간이 축에서도 화면에서도 사라진다.
     */
    @Test
    fun `워치독이 닫은 뒤 다시 녹음하면 새 원점은 리스가 식은 자리이고 그 사이는 UPLOAD 공백이다`() {
        val fixture = saveStartedFixture()
        val userId = requireNotNull(fixture.user.id)
        val startedAt = clock.instant().minusSeconds(300)
        saveAbandonedWithAudio(fixture, startedAt)
        closeStale()

        val next = saveReadySession(fixture)
        val attached = handler.attach(userId, requireNotNull(next.id), "tab-a")

        assertThat(attached.noteOffsetMs).isEqualTo(90_000)
        val gaps = getNoteTranscript(userId, requireNotNull(fixture.note.id)).gaps
        val lost = gaps.single { it.kind == AudioGaps.Kind.UPLOAD }
        assertThat(lost.startedAtMs).isEqualTo(50_000)
        assertThat(lost.endedAtMs).isEqualTo(90_000)
    }

    @Test
    fun `사람이 멈춘 뒤 다시 녹음하면 지금처럼 소리 끝에 이어 붙이고 PAUSE 다`() {
        val fixture = saveStartedFixture()
        val userId = requireNotNull(fixture.user.id)
        val stopped = saveAbandonedWithAudio(fixture, clock.instant().minusSeconds(300))
        handler.sealAudio(requireNotNull(stopped.id), 499, 499, 800_000)
        handler.complete(requireNotNull(stopped.id), stopped.ownerEpoch)

        val next = saveReadySession(fixture)
        val attached = handler.attach(userId, requireNotNull(next.id), "tab-a")

        assertThat(attached.noteOffsetMs).isEqualTo(50_000)
        val gaps = getNoteTranscript(userId, requireNotNull(fixture.note.id)).gaps
        assertThat(gaps.map { it.kind }).containsExactly(AudioGaps.Kind.PAUSE)
    }

    /** 소리 50초. 마지막 리스 갱신이 75초라 90초에 식었다. */
    private fun saveAbandonedWithAudio(fixture: MemberWithNote, startedAt: java.time.Instant): TranscriptionSession {
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            requireNotNull(fixture.user.id),
            startedAt.plusSeconds(60),
        )
        session.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.attach("tab-a", startedAt.plusSeconds(75))
        sessionJpaRepository.saveAndFlush(session)
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = requireNotNull(session.id),
                objectSeq = 0,
                s3Key = "audio/abandoned.pcm",
                bytes = 1_600_000,
                checksum = "c",
                firstChunkSeq = 0,
                lastChunkSeq = 499,
                captureStartSamples = 0,
                epoch = 1,
            ),
        )
        return session
    }

    private fun lockNoteThenSession(note: Note, session: TranscriptionSession): TranscriptionSession {
        noteJpaRepository.findByIdForUpdate(requireNotNull(note.id))
        return requireNotNull(sessionJpaRepository.findByIdForUpdate(requireNotNull(session.id)))
    }

    private fun saveStartedFixture(): MemberWithNote = fixtures.memberWithNote().also {
        it.note.startMeetingBy(requireNotNull(it.user.id))
        noteJpaRepository.saveAndFlush(it.note)
    }

    private fun saveActiveSession(note: Note, ownerId: String? = null, attachedEpochs: Int = 0): TranscriptionSession {
        val session =
            TranscriptionSession.create(requireNotNull(note.id), ownerId, clock.instant().plusSeconds(60))
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        repeat(attachedEpochs) { session.attach(null, clock.instant()) }
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun saveReadySession(fixture: MemberWithNote): TranscriptionSession = sessionJpaRepository.saveAndFlush(
        TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ),
    )

    private fun aliveRows(sessionId: String): Int = jdbcTemplate.queryForObject(
        "select count(*) from transcription_handover_alive where session_id = ?",
        Int::class.java,
        sessionId,
    )!!

    private fun findNote(note: Note): Note = noteJpaRepository.findById(requireNotNull(note.id)).orElseThrow()

    private fun findSession(session: TranscriptionSession): TranscriptionSession =
        sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
}
