package com.heymoa.transcription.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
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

        val result = handler(command(requireNotNull(session.id), 1))

        assertThat(result.sequence).isEqualTo(1)
        assertThat(segmentJpaRepository.findById(result.segmentId)).isPresent
    }

    @Test
    fun `ACTIVE가 아닌 세션에는 확정 전사를 저장하지 않는다`() {
        val session = saveSession(active = false)

        assertThatThrownBy { handler(command(requireNotNull(session.id), 1)) }
            .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
        assertThat(segmentJpaRepository.count()).isZero()
    }

    @Test
    fun `순서를 노트 안에서 이어 붙인다 - 클라이언트가 준 번호를 안 쓴다`() {
        // sequence 의 범위가 세션 내 → 노트 내로 바뀌었다. 같은 번호를 두 번 보내도
        // 서버가 다시 매기므로 충돌하지 않는다.
        val session = saveSession(active = true)

        val first = handler(command(requireNotNull(session.id), 1))
        val second = handler(command(requireNotNull(session.id), 1))

        assertThat(first.sequence).isEqualTo(1)
        assertThat(second.sequence).isEqualTo(2)
    }

    private fun saveSession(active: Boolean): TranscriptionSession {
        val note = fixtures.noteOnly()
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val session = TranscriptionSession.create(requireNotNull(note.id), now.plusSeconds(60))
        if (active) session.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun command(sessionId: String, sequence: Long) = PersistTranscriptSegmentCommand(
        sessionId,
        sequence,
        " 확정 전사 ",
        0,
        1000,
    )
}
