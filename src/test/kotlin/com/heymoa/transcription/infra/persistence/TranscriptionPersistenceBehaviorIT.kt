package com.heymoa.transcription.infra.persistence

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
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
            session.recordFinalChunkSeq(5)
            sessions.save(session)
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

        assertThat(inTx { sessionJpaRepository.openHandover(sessionId, 2) }).isZero()
        assertThat(inTx { sessionJpaRepository.openHandover(sessionId, 1) }).isEqualTo(1)
        assertThat(inTx { sessionJpaRepository.closeHandover(sessionId, 2, 1_000, "네", true) }).isZero()
        assertThat(inTx { sessionJpaRepository.recordHandoverHeard(sessionId, 1, 2, 5_000) }).isZero()
        assertThat(inTx { sessionJpaRepository.closeHandover(sessionId, 1, 1_000, "네", true) }).isEqualTo(1)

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
            beforeCommit = { seenWhileWaiting = noteRowLockFailure(noteId) },
        )

        // 55P03 = lock_not_available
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

    private companion object {
        val T0: Instant = Instant.parse("2026-07-13T00:00:00Z")
    }
}
