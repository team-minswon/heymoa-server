package com.heymoa.transcription.infra.persistence

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.lockNoteThenSession
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.UncategorizedSQLException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * APP-971. 이 저장소는 낙관적 락 어노테이션 없이 조건부 갱신 · 비관적 락 · 읽기 전용 컬럼 · 부분 갱신 · 변경 감지에 기댄다.
 * 그 동작을 JPA 매핑과 SQL 에서 직접 고정한다 — 서비스 시험이 우연히 지나가는 것이 아니라 조건 하나를 지우면 여기서 빨개진다.
 * 동작별로 어느 시험이 지키는지는 `docs/issues/APP-971-persistence-behavior-tests/plan.md` 의 표에 있다.
 */
class TranscriptionPersistenceBehaviorIT(
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val sessions: TranscriptionSessionStore,
    private val segmentJpaRepository: TranscriptSegmentStore,
    private val noteStore: NoteStore,
    private val noteRepository: NoteRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `리스 갱신 뒤 같은 트랜잭션에서 다시 읽으면 갱신된 값을 본다`() {
        val sessionId = requireNotNull(saveActive().id)
        val until = T0.plusSeconds(100)

        val seen = tx.execute {
            sessions.findById(sessionId).orElseThrow()
            sessionJpaRepository.renewLease(sessionId, 1, T0.plusSeconds(85), until)
            sessions.findById(sessionId).orElseThrow().leaseUntil
        }

        assertThat(seen).isEqualTo(until)
    }

    @Test
    fun `원점 기록은 영속성 컨텍스트를 비우지 않아 같은 트랜잭션에서 고친 세션이 그대로 커밋된다`() {
        val sessionId = requireNotNull(saveActive().id)

        tx.execute {
            val session = sessions.findById(sessionId).orElseThrow()
            session.recordFinalChunkSeq(3)
            sessions.save(session)
            sessionJpaRepository.recordCaptureOriginIfAbsent(sessionId, 16_000)
            // 비웠다면 이 세션은 분리돼 앞의 저장이 커밋에 안 실린다
            session.recordFinalChunkSeq(5)
            sessions.save(session)
            // 실린 엔티티는 갱신을 모른다 — 읽는 쪽이 `findCaptureOriginSamples` 로 따로 읽는 이유다
            assertThat(session.captureOriginSamples).isNull()
            assertThat(sessionJpaRepository.findCaptureOriginSamples(sessionId)).isEqualTo(16_000)
        }

        val saved = sessions.findById(sessionId).orElseThrow()
        assertThat(saved.finalChunkSeq).isEqualTo(5)
        assertThat(saved.captureOriginSamples).isEqualTo(16_000)
    }

    @Test
    fun `넘기기 컬럼은 엔티티 저장이 덮지 않고 네이티브 UPDATE 로만 바뀐다`() {
        val session = saveActive()
        val sessionId = requireNotNull(session.id)
        assertThat(inTx { sessionJpaRepository.openHandover(sessionId, 1) }).isEqualTo(1)

        // 넘기기를 열기 전에 실은 스냅샷이다. 엔티티는 읽기 전용이 아닌 열을 전부 UPDATE 한다
        session.attach(null, T0.plusSeconds(5))
        sessions.saveAndFlush(session)
        assertThat(sessions.findById(sessionId).orElseThrow().handoverFromEpoch).isEqualTo(1)

        assertThat(inTx { sessionJpaRepository.acceptHandover(sessionId, 2) }).isEqualTo(1)
        assertThat(inTx { sessionJpaRepository.recordHandoverHeard(sessionId, 1, 2, 7_000) }).isEqualTo(1)
        session.recordFinalChunkSeq(9)
        sessions.saveAndFlush(session)

        val open = sessions.findById(sessionId).orElseThrow()
        assertThat(open.finalChunkSeq).isEqualTo(9)
        assertThat(open.handoverFromEpoch).isEqualTo(1)
        assertThat(open.handoverToEpoch).isEqualTo(2)
        assertThat(open.handoverHeardMs).isEqualTo(7_000)

        assertThat(inTx { sessionJpaRepository.closeHandover(sessionId, 1, 45_600, "보입니다.", true) }).isEqualTo(1)
        session.recordFinalChunkSeq(10)
        sessions.saveAndFlush(session)

        val closed = sessions.findById(sessionId).orElseThrow()
        assertThat(closed.handoverCutMs).isEqualTo(45_600)
        assertThat(closed.handoverTail).isEqualTo("보입니다.")
        assertThat(closed.handoverCutAtEnd).isTrue()
    }

    @Test
    fun `조건이 안 맞는 넘기기 갱신은 행을 바꾸지 않는다`() {
        val sessionId = requireNotNull(saveActive().id)

        // 주인 에포크가 다르다
        assertThat(inTx { sessionJpaRepository.openHandover(sessionId, 2) }).isZero()
        assertThat(inTx { sessionJpaRepository.openHandover(sessionId, 1) }).isEqualTo(1)
        // 연 에포크가 다르다
        assertThat(inTx { sessionJpaRepository.closeHandover(sessionId, 2, 1_000, "네", true) }).isZero()
        // 지금 주인(1)이 아닌 에포크의 들은 끝은 안 적는다
        assertThat(inTx { sessionJpaRepository.recordHandoverHeard(sessionId, 1, 2, 5_000) }).isZero()
        assertThat(inTx { sessionJpaRepository.closeHandover(sessionId, 1, 1_000, "네", true) }).isEqualTo(1)

        // 자른 뒤에는 넘겨받지도, 들은 끝을 적지도, 거두지도 못한다
        assertThat(inTx { sessionJpaRepository.acceptHandover(sessionId, 2) }).isZero()
        assertThat(inTx { sessionJpaRepository.recordHandoverHeard(sessionId, 1, 1, 5_000) }).isZero()
        assertThat(inTx { sessionJpaRepository.abandonHandover(sessionId, 1) }).isZero()

        val session = sessions.findById(sessionId).orElseThrow()
        assertThat(session.handoverFromEpoch).isEqualTo(1)
        assertThat(session.handoverCutMs).isEqualTo(1_000)
        assertThat(session.handoverToEpoch).isNull()
        assertThat(session.handoverHeardMs).isNull()
    }

    @Test
    fun `닫힌 세션에는 넘기기를 열지 못하고 원점도 한 번만 적힌다`() {
        val session = saveActive()
        val sessionId = requireNotNull(session.id)
        assertThat(inTx { sessionJpaRepository.recordCaptureOriginIfAbsent(sessionId, 16_000) }).isEqualTo(1)
        assertThat(inTx { sessionJpaRepository.recordCaptureOriginIfAbsent(sessionId, 8_000) }).isZero()
        session.complete(T0.plusSeconds(10))
        sessions.saveAndFlush(session)

        assertThat(inTx { sessionJpaRepository.openHandover(sessionId, 1) }).isZero()
        assertThat(sessions.findById(sessionId).orElseThrow().handoverFromEpoch).isNull()
        assertThat(sessionJpaRepository.findCaptureOriginSamples(sessionId)).isEqualTo(16_000)
    }

    @Test
    fun `세션을 잠글 때 회의 행을 먼저 잠근 채 세션 행을 기다린다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val sessionId = requireNotNull(saveActive(noteId).id)
        var seenWhileWaiting: Throwable? = null

        commitBehind(
            transactionManager,
            held = { sessionJpaRepository.findByIdForUpdate(sessionId) },
            blocked = { tx.execute { sessionRepository.lockNoteThenSession(noteRepository, sessionId) } },
            // 막힌 쪽은 세션 행에서 줄 서 있다. 회의 행이 이미 잠겨 있어야 노트 → 세션 순서다
            beforeCommit = { seenWhileWaiting = noteRowLockFailure(noteId) },
        )

        // 55P03 = lock_not_available. nowait 이 못 잡았다는 것은 막힌 쪽이 회의 행을 쥐고 있다는 뜻이다
        assertThat(seenWhileWaiting).isInstanceOf(UncategorizedSQLException::class.java)
        assertThat((seenWhileWaiting as UncategorizedSQLException).sqlException?.sqlState).isEqualTo("55P03")
    }

    @Test
    fun `세션과 회의를 명시 저장하면 두 변경이 커밋에 실린다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val userId = requireNotNull(fixture.user.id)
        val sessionId = requireNotNull(saveActive(noteId).id)

        tx.execute {
            val lockedNote = requireNotNull(noteRepository.findByIdForUpdate(noteId))
            lockedNote.startMeetingBy(userId)
            noteRepository.save(lockedNote)
            val locked = requireNotNull(sessions.findByIdForUpdate(sessionId))
            locked.complete(T0.plusSeconds(30))
            sessions.save(locked)
        }

        val savedNote = noteStore.findById(noteId).orElseThrow()
        assertThat(savedNote.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(savedNote.meetingStartedById).isEqualTo(userId)
        val savedSession = sessions.findById(sessionId).orElseThrow()
        assertThat(savedSession.status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(savedSession.endedAt).isEqualTo(T0.plusSeconds(30))
    }

    @Test
    fun `롤백한 트랜잭션의 노트 변경은 남지 않는다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)

        runCatching {
            tx.execute {
                val locked = requireNotNull(noteRepository.findByIdForUpdate(noteId))
                locked.startMeetingBy(requireNotNull(fixture.user.id))
                noteRepository.save(locked)
                error("롤백")
            }
        }

        assertThat(noteStore.findById(noteId).orElseThrow().meetingStatus).isEqualTo(MeetingStatus.NOT_STARTED)
    }

    @Test
    fun `화자를 붙여도 본문과 토큰 열을 다시 쓰지 않는다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val sessionId = requireNotNull(saveActive(noteId).id)
        val segment = TranscriptSegment.create(sessionId, noteId, 1, "원래 본문", 0, 1_000, """[{"text":"원래"}]""")
        val segmentId = requireNotNull(segmentJpaRepository.saveAndFlush(segment).id)

        tx.execute {
            val loaded = segmentJpaRepository.findById(segmentId).orElseThrow()
            // 엔티티가 모르는 사이 다른 쓰기가 본문과 토큰을 바꿨다. 전체 UPDATE 라면 이 둘이 엔티티 값으로 되돌아간다
            jdbc.update("update transcript_segments set text = '바뀐 본문', tokens = '[]'::jsonb where id = ?", segmentId)
            loaded.assignSpeaker("A")
            segmentJpaRepository.save(loaded)
        }

        val row = jdbc.queryForMap(
            "select text, tokens::text as tokens, speaker_label from transcript_segments where id = ?",
            segmentId,
        )
        assertThat(row["speaker_label"]).isEqualTo("A")
        assertThat(row["text"]).isEqualTo("바뀐 본문")
        assertThat(row["tokens"]).isEqualTo("[]")
    }

    /**
     * 같은 규칙이 SQL(`sumEndedDurationMs`)과 Kotlin(`MeetingAxis`)에 복제돼 있다. 갈리면 다음 세션의 원점과 화면의 녹음 시계가
     * 어긋난다. 입력마다 노트 하나·세션 하나로 SQL 합을 얻고, `MeetingAxis` 가 같은 행에서 낸 값과 맞댄다.
     */
    @Test
    fun `회의 축 길이는 SQL 과 MeetingAxis 가 같은 입력에서 같은 값을 낸다`() {
        val cases = listOf(
            EndedCase("벽시계만", endedAfterMs = 60_000),
            EndedCase("봉인된 캡처 길이", endedAfterMs = 60_000, captureSpan = 940_000),
            EndedCase("0 으로 봉인되면 벽시계", endedAfterMs = 10_000, captureSpan = 0),
            EndedCase("레이트가 다른 캡처", endedAfterMs = 60_000, captureSpan = 100_000, sampleRate = 44_100),
            EndedCase("레이트가 비면 계약 레이트", endedAfterMs = 60_000, captureSpan = 100_000, sampleRate = null),
            EndedCase("밀리초 미만은 버린다", endedAfterMs = 0, endedExtraMicros = 900),
            EndedCase("시계가 거꾸로 가면 0", endedAfterMs = -1),
            EndedCase("끊김 - 리스가 종료보다 늦으면 종료까지", 150_000, HEARTBEAT, 800_000, leaseAfterMs = 200_000),
            EndedCase("끊김 - 리스가 식은 자리가 소리보다 길면 그 자리", 150_000, HEARTBEAT, 800_000, leaseAfterMs = 90_000),
            EndedCase("끊김 - 리스가 소리보다 짧으면 소리", 150_000, HEARTBEAT, 800_000, leaseAfterMs = 20_000),
            EndedCase("끊김 - 리스가 없으면 종료까지", 150_000, HEARTBEAT, 800_000),
            EndedCase("끊김이 아니면 리스를 안 본다", 150_000, MEETING_ENDED, 800_000, leaseAfterMs = 90_000),
        )

        cases.forEach { case ->
            val noteId = requireNotNull(fixtures.noteOnly().id)
            val session = sessions.findById(saveEnded(noteId, case)).orElseThrow()
            val expected = MeetingAxis.sessionLengthMs(
                requireNotNull(session.startedAt),
                requireNotNull(session.endedAt),
                session.captureSpanSamples,
                session.sampleRate,
                MeetingAxis.abandonedUntil(session.endReason, session.endedAt, session.leaseUntil),
            )

            assertThat(sessionJpaRepository.sumEndedDurationMs(noteId)).describedAs(case.name).isEqualTo(expected)
        }
    }

    private fun <T : Any> inTx(block: () -> T): T = requireNotNull(tx.execute { block() })

    private fun noteRowLockFailure(noteId: String): Throwable? {
        val probe = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        return runCatching {
            probe.execute { jdbc.queryForList("select id from notes where id = ? for update nowait", noteId) }
        }.exceptionOrNull()
    }

    private fun saveActive(noteId: String = requireNotNull(fixtures.noteOnly().id)): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, null, T0.plusSeconds(60))
        session.activate(T0, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.attach(null, T0)
        return sessions.saveAndFlush(session)
    }

    private fun saveEnded(noteId: String, case: EndedCase): String {
        val endedAt = T0.plusMillis(case.endedAfterMs).plusNanos(case.endedExtraMicros * 1_000)
        val session = TranscriptionSession.create(noteId, null, T0.plusSeconds(60))
        session.activate(T0, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        case.leaseAfterMs?.let { session.attach(null, T0.plusMillis(it).minus(TranscriptionSession.LEASE_TTL)) }
        case.captureSpan?.let { session.recordAudio(0, it) }
        if (case.reason == null) session.complete(endedAt) else session.interrupt(case.reason, endedAt)
        val id = requireNotNull(sessions.saveAndFlush(session).id)
        if (case.sampleRate != CaptureContract.SAMPLE_RATE) {
            jdbc.update("update transcription_sessions set sample_rate = ? where id = ?", case.sampleRate, id)
        }
        return id
    }

    private data class EndedCase(
        val name: String,
        val endedAfterMs: Long,
        val reason: TranscriptionSessionEndReason? = null,
        val captureSpan: Long? = null,
        val sampleRate: Int? = CaptureContract.SAMPLE_RATE,
        val leaseAfterMs: Long? = null,
        val endedExtraMicros: Long = 0,
    )

    private companion object {
        val T0: Instant = Instant.parse("2026-07-13T00:00:00Z")
        val HEARTBEAT = TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
        val MEETING_ENDED = TranscriptionSessionEndReason.MEETING_ENDED
    }
}
