package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.UtteranceAccumulator
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent.Token
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant

class PersistTranscriptSegmentHandlerIT(
    private val handler: PersistTranscriptSegmentHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val fixtures: Fixtures,
    private val noteJpaRepository: NoteJpaRepository,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `ACTIVE 세션에 확정 전사를 저장한다`() {
        val session = saveSession(active = true)

        val result = requireNotNull(handler(command(requireNotNull(session.id))))

        assertThat(result.sequence).isEqualTo(1)
        assertThat(segmentJpaRepository.findById(result.segmentId)).isPresent
    }

    // 옛 부착은 밀려난 걸 알기 전까지 업체 응답을 저장하고, 새 부착은 같은 소리를 다시 받아 전사한다.
    // 둘 다 사는 발화는 먼저 저장된 것 하나다(docker 실측 re/0925-201730-web-reset)
    @Test
    fun `같은 세션에 먼저 저장된 발화와 겹친 말은 빼고 저장한다`() {
        val session = saveSession(active = true)
        val sessionId = requireNotNull(session.id)
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(sessionId, session.noteId, 1, "c330 c335", 33_000, 34_000),
        )

        val result = requireNotNull(
            handler(
                PersistTranscriptSegmentCommand(
                    sessionId,
                    utterance(token("c330", 0, 500), token(" c335", 500, 1_000), token(" c340", 1_000, 1_100)) {
                        33_000 + it
                    },
                ),
            ),
        )

        assertThat(result.text).isEqualTo("c340")
        assertThat(result.startedAtMs).isEqualTo(34_000)
        assertThat(result.endedAtMs).isEqualTo(34_100)
    }

    @Test
    fun `먼저 저장된 발화가 전부 덮으면 저장하지 않는다`() {
        val session = saveSession(active = true)
        val sessionId = requireNotNull(session.id)
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(sessionId, session.noteId, 1, "c330 c335", 33_000, 34_000),
        )

        val result = handler(
            PersistTranscriptSegmentCommand(sessionId, utterance(token("c332", 200, 700)) { 33_000 + it }),
        )

        assertThat(result).isNull()
        assertThat(segmentJpaRepository.count()).isEqualTo(1)
    }

    @Test
    fun `ACTIVE가 아닌 세션에는 확정 전사를 저장하지 않는다`() {
        val session = saveSession(active = false)

        assertThatThrownBy { handler(command(requireNotNull(session.id))) }
            .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
        assertThat(segmentJpaRepository.count()).isZero()
    }

    /**
     * D-10. 회의가 끝나면 ai 가 곧바로 그 경계를 본다. 그 뒤에 행이 붙으면 lane 이 `BLOCKED_CONTRACT` 가 되고
     * DB UPDATE 로만 풀린다. 그래서 유예가 지난 늦은 발화는 사유와 상관없이 받지 않고, 잃은 것을 사람이 보게 ERROR 로 남긴다.
     */
    @Test
    fun `유예가 지난 닫힌 세션에는 어떤 사유로 닫혔어도 늦은 발화를 저장하지 않고 ERROR 로 남긴다`() {
        TranscriptionSessionEndReason.entries.forEach { reason ->
            val session = saveSession(active = true)
            session.interrupt(reason, Instant.parse("2026-07-13T00:00:10Z"))
            sessionJpaRepository.saveAndFlush(session)

            val lines = LogCapture(PersistTranscriptSegmentHandler::class).use { logs ->
                assertThatThrownBy { handler(command(requireNotNull(session.id), startMs = 7_000)) }
                    .describedAs("종료 사유: $reason")
                    .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
                logs.lines("종료된 세션에 온 발화를 버립니다", Level.ERROR)
            }
            assertThat(lines.single()).contains(
                "sessionId=${session.id}",
                "sessionStatus=INTERRUPTED",
                "endReason=$reason",
                "startedAtMs=7000",
            )
        }
        assertThat(segmentJpaRepository.count()).isZero()
    }

    // docker QA p51final web-refresh: 다른 서버의 새 시작이 옛 세션을 닫은 0.5초 뒤, 옛 부착의 업체 마무리(3초)가 낸
    // 마지막 발화가 왔다. 회의는 안 끝났으니 경계 뒤 행이 아니다
    @Test
    fun `같은 탭의 새 시작으로 닫힌 뒤 1초에 온 늦은 발화는 저장하고 INFO 로 남긴다`() {
        val session = closedSession(closedAgo = Duration.ofSeconds(1))

        val (result, lines) = LogCapture(PersistTranscriptSegmentHandler::class).use { logs ->
            handler(command(requireNotNull(session.id), startMs = 40_000)) to
                logs.lines("새 시작으로 닫힌 세션의 늦은 발화를 저장합니다", Level.INFO)
        }

        assertThat(result).isNotNull
        assertThat(segmentJpaRepository.count()).isEqualTo(1)
        assertThat(lines.single()).contains("sessionId=${session.id}", "startedAtMs=40000")
    }

    @Test
    fun `새 시작으로 닫혔어도 유예 10초가 지나 온 발화는 거절하고 ERROR 로 남긴다`() {
        val session = closedSession(closedAgo = Duration.ofSeconds(11))

        assertRejected(session)
    }

    @Test
    fun `회의 종료로 방금 닫힌 세션의 늦은 발화는 여전히 거절한다`() {
        val session = closedSession(
            closedAgo = Duration.ofSeconds(1),
            reason = TranscriptionSessionEndReason.MEETING_ENDED,
        )

        assertRejected(session)
    }

    // 워치독과 남의 시작도 HEARTBEAT_TIMEOUT 을 남긴다. 그 둘은 리스가 식고 abandon-after(60초)가 지나야 닫는다
    @Test
    fun `워치독이 방금 닫은 세션의 늦은 발화는 거절한다`() {
        val session = closedSession(closedAgo = Duration.ofSeconds(1), attachedBeforeClose = Duration.ofSeconds(80))

        assertRejected(session)
    }

    @Test
    fun `새 시작으로 닫힌 뒤라도 회의가 이미 끝났으면 늦은 발화를 거절한다`() {
        val note = fixtures.noteOnly()
        note.startMeetingBy(requireNotNull(fixtures.user().id))
        note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(note)
        val session = closedSession(closedAgo = Duration.ofSeconds(1), noteId = requireNotNull(note.id))

        assertRejected(session)
    }

    @Test
    fun `새 시작으로 닫힌 세션의 늦은 발화가 새 세션 발화와 회의 축에서 겹쳐도 둘 다 남고 조회는 축 순서라 번호가 뒤집혀 보인다`() {
        val old = closedSession(closedAgo = Duration.ofSeconds(1))
        val now = clock.instant()
        val current = TranscriptionSession.create(old.noteId, null, now.plusSeconds(60))
        current.activate(now.minusMillis(500), 30_000, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessionJpaRepository.saveAndFlush(current)

        val fresh = requireNotNull(handler(command(requireNotNull(current.id), startMs = 40_000)))
        val late = requireNotNull(handler(command(requireNotNull(old.id), startMs = 39_500)))

        assertThat(fresh.sequence).isEqualTo(1)
        assertThat(late.sequence).isEqualTo(2)
        assertThat(transcriptQueryDao.findAllByNoteId(old.noteId).map { it.sequence to it.startedAtMs })
            .containsExactly(2L to 39_500L, 1L to 40_000L)
    }

    @Test
    fun `순서를 노트 안에서 이어 붙인다 - 클라이언트가 준 번호를 안 쓴다`() {
        // sequence 의 범위가 세션 내 → 노트 내로 바뀌었다. 같은 번호를 두 번 보내도
        // 서버가 다시 매기므로 충돌하지 않는다.
        val session = saveSession(active = true)

        val first = requireNotNull(handler(command(requireNotNull(session.id), startMs = 0)))
        val second = requireNotNull(handler(command(requireNotNull(session.id), startMs = 1_000)))

        assertThat(first.sequence).isEqualTo(1)
        assertThat(second.sequence).isEqualTo(2)
    }

    private fun saveSession(active: Boolean): TranscriptionSession {
        val note = fixtures.noteOnly()
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val session = TranscriptionSession.create(requireNotNull(note.id), null, now.plusSeconds(60))
        if (active) session.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        return sessionJpaRepository.saveAndFlush(session)
    }

    /** 한 탭이 붙어 리스를 민 뒤 [attachedBeforeClose] 만에 [reason] 으로 닫혔다. 기본은 같은 탭의 새 시작이다 (D-16). */
    private fun closedSession(
        closedAgo: Duration,
        reason: TranscriptionSessionEndReason = TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT,
        attachedBeforeClose: Duration = Duration.ofSeconds(2),
        noteId: String = requireNotNull(fixtures.noteOnly().id),
    ): TranscriptionSession {
        val closedAt = clock.instant().minus(closedAgo)
        val session = TranscriptionSession.create(noteId, null, closedAt.plusSeconds(60))
        session.activate(
            closedAt.minusSeconds(120),
            0,
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )
        session.attach("tab-1", closedAt.minus(attachedBeforeClose))
        session.interrupt(reason, closedAt)
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun assertRejected(session: TranscriptionSession) {
        val lines = LogCapture(PersistTranscriptSegmentHandler::class).use { logs ->
            assertThatThrownBy { handler(command(requireNotNull(session.id), startMs = 40_000)) }
                .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
            logs.lines("종료된 세션에 온 발화를 버립니다", Level.ERROR)
        }
        assertThat(lines.single()).contains("sessionId=${session.id}", "endReason=${session.endReason}")
        assertThat(segmentJpaRepository.count()).isZero()
    }

    private fun command(sessionId: String, startMs: Long = 0) =
        PersistTranscriptSegmentCommand(sessionId, utterance(token(" 확정 전사 ", startMs, startMs + 1_000)) { it })

    private fun token(text: String, startMs: Long, endMs: Long) = Token(text, startMs, endMs, true, null, null)

    private fun utterance(vararg tokens: Token, toMeetingMs: (Long) -> Long): UtteranceAccumulator.Utterance {
        val accumulator = UtteranceAccumulator()
        accumulator.accept(tokens.toList(), toMeetingMs)
        return requireNotNull(accumulator.drain(toMeetingMs))
    }
}
