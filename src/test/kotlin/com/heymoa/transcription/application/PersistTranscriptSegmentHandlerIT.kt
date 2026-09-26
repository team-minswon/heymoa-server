package com.heymoa.transcription.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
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
import java.time.Instant

class PersistTranscriptSegmentHandlerIT(
    private val handler: PersistTranscriptSegmentHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val fixtures: Fixtures,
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

    @Test
    fun `회의 종료로 중단된 세션에는 늦게 도착한 마지막 발화를 저장한다`() {
        val session = saveSession(active = true)
        session.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, Instant.parse("2026-07-13T00:00:10Z"))
        sessionJpaRepository.saveAndFlush(session)

        val result = requireNotNull(handler(command(requireNotNull(session.id))))

        assertThat(result.sequence).isEqualTo(1)
        val saved = segmentJpaRepository.findById(result.segmentId).orElseThrow()
        assertThat(saved.transcriptionSessionId).isEqualTo(session.id)
        assertThat(saved.text).isEqualTo("확정 전사")
    }

    @Test
    fun `회의 종료가 아닌 사유로 중단된 세션에는 늦은 발화를 저장하지 않는다`() {
        TranscriptionSessionEndReason.entries
            .filter { it != TranscriptionSessionEndReason.MEETING_ENDED }
            .forEach { reason ->
                val session = saveSession(active = true)
                session.interrupt(reason, Instant.parse("2026-07-13T00:00:10Z"))
                sessionJpaRepository.saveAndFlush(session)

                assertThatThrownBy { handler(command(requireNotNull(session.id))) }
                    .describedAs("종료 사유: $reason")
                    .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
            }
        assertThat(segmentJpaRepository.count()).isZero()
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

    private fun command(sessionId: String, startMs: Long = 0) =
        PersistTranscriptSegmentCommand(sessionId, utterance(token(" 확정 전사 ", startMs, startMs + 1_000)) { it })

    private fun token(text: String, startMs: Long, endMs: Long) = Token(text, startMs, endMs, true, null, null)

    private fun utterance(vararg tokens: Token, toMeetingMs: (Long) -> Long): UtteranceAccumulator.Utterance {
        val accumulator = UtteranceAccumulator()
        accumulator.accept(tokens.toList(), toMeetingMs)
        return requireNotNull(accumulator.drain(toMeetingMs))
    }
}
