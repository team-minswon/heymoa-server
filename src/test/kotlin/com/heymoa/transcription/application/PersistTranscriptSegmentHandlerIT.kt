package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.UtteranceAccumulator
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant

class PersistTranscriptSegmentHandlerIT(
    private val handler: PersistTranscriptSegmentHandler,
    private val sessionJpaRepository: TranscriptionSessionStore,
    private val segmentJpaRepository: TranscriptSegmentStore,
    private val fixtures: Fixtures,
    private val noteStore: NoteStore,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `ACTIVE 세션에 확정 전사를 저장한다`() {
        val session = saveSession(active = true)

        val result = requireNotNull(handler(command(requireNotNull(session.id))))

        assertThat(result.sequence).isEqualTo(1)
        assertThat(segmentJpaRepository.findById(result.segmentId)).isPresent
    }

    @Test
    fun `업체가 토큰에 붙인 화자 같은 필드도 tokens 열에 남긴다`() {
        val session = saveSession(active = true)
        val spoken = TranscriptToken(" 안녕 ", 0, 400, true, null, null, mapOf("speaker" to "2"))
        val command = PersistTranscriptSegmentCommand(
            requireNotNull(session.id),
            utterance(spoken) { it },
            clock.instant(),
        )

        val result = requireNotNull(handler(command))

        val tokens = requireNotNull(segmentJpaRepository.findById(result.segmentId).get().tokens)
        // jsonb 가 `"키": 값` 으로 다시 쓴다
        assertThat(tokens).contains("\"speaker\": \"2\"", "\"text\": \" 안녕 \"")
    }

    @Test
    fun `tokens 열의 토큰은 스트림 시각과 함께 회의 축 시각을 남긴다`() {
        val session = saveSession(active = true)
        val command = PersistTranscriptSegmentCommand(
            requireNotNull(session.id),
            utterance(token(" 이어서 ", 200, 700)) { 600_000 + it },
            clock.instant(),
        )

        val result = requireNotNull(handler(command))

        val tokens = requireNotNull(segmentJpaRepository.findById(result.segmentId).get().tokens)
        assertThat(tokens).contains("\"startMs\": 200", "\"meetingStartMs\": 600200", "\"meetingEndMs\": 600700")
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
                    clock.instant(),
                ),
            ),
        )

        assertThat(result.text).isEqualTo("c340")
        assertThat(result.startedAtMs).isEqualTo(34_000)
        assertThat(result.endedAtMs).isEqualTo(34_100)
    }

    // 업체의 토큰 시각이 이웃과 겹치면, 쪼갠 앞 조각의 끝이 뒤 조각의 첫 토큰을 덮어 위의 중복 제거가 그 말을 지운다(codex 적대 리뷰 APP-1017)
    @Test
    fun `길이 상한으로 쪼갠 조각을 차례로 저장해도 겹친 토큰 시각 때문에 지워지는 말이 없다`() {
        val session = saveSession(active = true)
        val sessionId = requireNotNull(session.id)
        val accumulator = UtteranceAccumulator(10_000)
        // 모든 토큰이 다음 토큰과 100ms 겹친다
        val tokens = (0 until 60).map { i -> token(" 말$i", i * 500L, i * 500L + 600) }
        val pieces = tokens.flatMap { accumulator.accept(listOf(it)) { ms -> ms }.completed } +
            listOfNotNull(accumulator.drain { it })

        pieces.forEach { handler(PersistTranscriptSegmentCommand(sessionId, it, clock.instant())) }

        val saved = segmentJpaRepository.findAll().sortedBy { it.sequence }.joinToString(" ") { it.text }
        assertThat(pieces.size).isGreaterThan(1)
        assertThat(saved).isEqualTo((0 until 60).joinToString(" ") { "말$it" })
    }

    // 폴백은 저장된 행만 본다. 길이로 쪼갠 행의 끝을 발화 끝으로 보면 새 스트림의 발화 끝을 그 끝으로 오인한다
    @Test
    fun `길이 상한으로 쪼갠 행이 가장 늦게 저장됐으면 폴백 이음매는 발화 끝이 아니다`() {
        val session = saveSession(active = true)
        val sessionId = requireNotNull(session.id)
        val accumulator = UtteranceAccumulator(10_000)
        val tokens = (0 until 30).map { i -> token(" 말$i", i * 500L, i * 500L + 400) }
        val pieces = tokens.flatMap { accumulator.accept(listOf(it)) { ms -> ms }.completed }

        pieces.forEach { handler(PersistTranscriptSegmentCommand(sessionId, it, clock.instant())) }

        assertThat(handoverHandler.lastTranscribed(sessionId, null)?.atEnd).isFalse()
    }

    @Test
    fun `발화 끝으로 닫은 행이 가장 늦게 저장됐으면 폴백 이음매는 발화 끝이다`() {
        val session = saveSession(active = true)
        val sessionId = requireNotNull(session.id)

        handler(command(sessionId))

        assertThat(handoverHandler.lastTranscribed(sessionId, null)?.atEnd).isTrue()
    }

    @Test
    fun `먼저 저장된 발화가 전부 덮으면 저장하지 않는다`() {
        val session = saveSession(active = true)
        val sessionId = requireNotNull(session.id)
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(sessionId, session.noteId, 1, "c330 c335", 33_000, 34_000),
        )

        val result = handler(
            PersistTranscriptSegmentCommand(
                sessionId,
                utterance(token("c332", 200, 700)) {
                    33_000 + it
                },
                clock.instant(),
            ),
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
     * DB UPDATE 로만 풀린다. 그래서 유예가 지난 늦은 발화는 사유와 상관없이 받지 않는다. 회의 종료로 버린 것은 정책대로라
     * WARN, 나머지는 사람이 봐야 해서 ERROR 다. 소리는 S3 에 남고 화면은 「못 올린 N초」로 알린다.
     */
    @Test
    fun `유예가 지난 닫힌 세션에는 어떤 사유로 닫혔어도 늦은 발화를 저장하지 않고 회의 종료만 WARN 나머지는 ERROR 로 남긴다`() {
        TranscriptionSessionEndReason.entries.forEach { reason ->
            val session = saveSession(active = true)
            session.interrupt(reason, Instant.parse("2026-07-13T00:00:10Z"))
            sessionJpaRepository.saveAndFlush(session)
            val level = if (reason == TranscriptionSessionEndReason.MEETING_ENDED) Level.WARN else Level.ERROR

            val lines = LogCapture(PersistTranscriptSegmentHandler::class).use { logs ->
                assertThatThrownBy { handler(command(requireNotNull(session.id), startMs = 7_000)) }
                    .describedAs("종료 사유: $reason")
                    .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
                logs.lines("종료된 세션의 발화 거절", level)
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
                logs.lines("늦은 발화 저장 완료", Level.INFO)
        }

        assertThat(result).isNotNull
        assertThat(segmentJpaRepository.count()).isEqualTo(1)
        assertThat(lines.single()).contains("sessionId=${session.id}", "sessionStatus=INTERRUPTED", "startedAtMs=40000")
    }

    // codex 적대적 리뷰 P1: 옛 부착이 끊겨 업체 마무리(3초) 중일 때 새 부착이 붙자마자 stop 하면, 새 부착은 자기 갈래만
    // 기다리고 COMPLETED 로 닫는다. 옛 부착의 마지막 발화는 그 뒤에 온다. 그 소리는 이미 S3 에 있어 새 부착이 다시 전사하지 않는다
    @Test
    fun `정상 stop 으로 닫힌 뒤 1초에 온 옛 부착의 늦은 발화는 저장하고 INFO 로 남긴다`() {
        val session = completedSession(closedAgo = Duration.ofSeconds(1))

        val (result, lines) = LogCapture(PersistTranscriptSegmentHandler::class).use { logs ->
            handler(command(requireNotNull(session.id), startMs = 40_000)) to
                logs.lines("늦은 발화 저장 완료", Level.INFO)
        }

        assertThat(result).isNotNull
        assertThat(segmentJpaRepository.count()).isEqualTo(1)
        assertThat(lines.single()).contains("sessionId=${session.id}", "sessionStatus=COMPLETED")
    }

    // codex 적대적 리뷰 2차 P1: 서버가 녹음 중에 받은 발화를 DB 장애로 줄에 두었는데, 그새 다른 서버에서 정상 stop 되고 DB 가
    // 10초 넘어 돌아오면 저장 시각으로 유예를 재 정상 발화를 버렸다. 유예는 업체에게서 받은 시각으로 잰다
    @Test
    fun `정상 stop 전에 받은 발화는 DB 가 늦게 돌아와 유예가 지난 뒤 저장해도 받는다`() {
        val session = completedSession(closedAgo = Duration.ofSeconds(60))

        val result = handler(
            command(requireNotNull(session.id), startMs = 40_000, receivedAt = clock.instant().minusSeconds(61)),
        )

        assertThat(result).isNotNull
        assertThat(segmentJpaRepository.count()).isEqualTo(1)
    }

    @Test
    fun `정상 stop 으로 닫혔어도 유예 10초가 지나 온 발화는 거절하고 ERROR 로 남긴다`() {
        assertRejected(completedSession(closedAgo = Duration.ofSeconds(11)))
    }

    @Test
    fun `정상 stop 으로 닫힌 뒤라도 회의가 이미 끝났으면 늦은 발화를 WARN 으로 거절한다`() {
        val note = fixtures.noteOnly()
        note.startMeetingBy(requireNotNull(fixtures.user().id))
        note.endMeeting(clock.instant())
        noteStore.saveAndFlush(note)

        assertRejected(
            completedSession(closedAgo = Duration.ofSeconds(1), noteId = requireNotNull(note.id)),
            Level.WARN,
        )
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

        assertRejected(session, Level.WARN)
    }

    // 워치독과 남의 시작도 HEARTBEAT_TIMEOUT 을 남긴다. 그 둘은 리스가 식고 abandon-after(60초)가 지나야 닫는다
    @Test
    fun `워치독이 방금 닫은 세션의 늦은 발화는 거절한다`() {
        val session = closedSession(closedAgo = Duration.ofSeconds(1), attachedBeforeClose = Duration.ofSeconds(80))

        assertRejected(session)
    }

    @Test
    fun `새 시작으로 닫힌 뒤라도 회의가 이미 끝났으면 늦은 발화를 WARN 으로 거절한다`() {
        val note = fixtures.noteOnly()
        note.startMeetingBy(requireNotNull(fixtures.user().id))
        note.endMeeting(clock.instant())
        noteStore.saveAndFlush(note)
        val session = closedSession(closedAgo = Duration.ofSeconds(1), noteId = requireNotNull(note.id))

        assertRejected(session, Level.WARN)
    }

    @Test
    fun `새 시작으로 닫힌 세션의 늦은 발화가 새 세션 발화와 회의 축에서 겹쳐도 둘 다 남고 조회는 축 순서라 번호가 뒤집혀 보인다`() {
        val old = closedSession(closedAgo = Duration.ofSeconds(1))
        val now = clock.instant()
        val draft = TranscriptionSession.create(old.noteId, null, now.plusSeconds(60))
        draft.activate(now.minusMillis(500), 30_000, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        val current = sessionJpaRepository.saveAndFlush(draft)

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

    private fun completedSession(
        closedAgo: Duration,
        noteId: String = requireNotNull(fixtures.noteOnly().id),
    ): TranscriptionSession {
        val closedAt = clock.instant().minus(closedAgo)
        val session = TranscriptionSession.create(noteId, null, closedAt.plusSeconds(60))
        session.activate(closedAt.minusSeconds(120), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.attach("tab-1", closedAt.minusSeconds(1))
        session.complete(closedAt)
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun assertRejected(session: TranscriptionSession, level: Level = Level.ERROR) {
        val lines = LogCapture(PersistTranscriptSegmentHandler::class).use { logs ->
            assertThatThrownBy { handler(command(requireNotNull(session.id), startMs = 40_000)) }
                .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
            logs.lines("종료된 세션의 발화 거절", level)
        }
        assertThat(lines.single()).contains("sessionId=${session.id}", "endReason=${session.endReason}")
        assertThat(segmentJpaRepository.count()).isZero()
    }

    private fun command(sessionId: String, startMs: Long = 0, receivedAt: Instant = clock.instant()) =
        PersistTranscriptSegmentCommand(
            sessionId,
            utterance(token(" 확정 전사 ", startMs, startMs + 1_000)) { it },
            receivedAt,
        )

    private fun token(text: String, startMs: Long, endMs: Long) =
        TranscriptToken(text, startMs, endMs, true, null, null)

    private fun utterance(vararg tokens: TranscriptToken, toMeetingMs: (Long) -> Long): UtteranceAccumulator.Utterance {
        val accumulator = UtteranceAccumulator()
        accumulator.accept(tokens.toList(), toMeetingMs)
        return requireNotNull(accumulator.drain(toMeetingMs))
    }
}
