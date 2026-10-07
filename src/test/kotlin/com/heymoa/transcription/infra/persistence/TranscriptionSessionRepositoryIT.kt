package com.heymoa.transcription.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class TranscriptionSessionRepositoryIT(
    private val sessionJpaRepository: TranscriptionSessionStore,
    private val noteQueryDao: NoteQueryDao,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `한 노트에는 하나의 열린 세션만 저장할 수 있다`() {
        val note = fixtures.noteOnly()
        sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))

        assertThatThrownBy {
            sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    /**
     * **밀리초까지 센다.** 전에는 양 끝을 각각 초 단위로 버린 뒤 1000 을 곱해서 세션마다
     * 최대 ~2초가 어긋났고, 같은 길이를 `Duration.between` 으로 재는 `NoteQueryDaoImpl` 과
     * 값이 달랐다. 그 위에 이벤트를 세우면 새로고침할 때마다 녹음 시계가 튄다.
     */
    @Test
    fun `끝난 세션들의 길이 합을 밀리초까지 센다`() {
        val note = fixtures.noteOnly()
        val noteId = requireNotNull(note.id)
        // 1.5초 + 2.25초. 초 단위로 버리면 1000 + 2000 = 3000 이 나온다.
        saveEnded(noteId, "2026-07-13T00:00:00.500Z", "2026-07-13T00:00:02.000Z")
        saveEnded(noteId, "2026-07-13T00:01:00.750Z", "2026-07-13T00:01:03.000Z")

        assertThat(sessionJpaRepository.sumEndedDurationMs(noteId)).isEqualTo(3_750)
    }

    @Test
    fun `밀리초 미만 세션은 각자 버리고 시계 역행은 0으로 맞춘다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        saveEnded(noteId, "2026-07-13T00:00:00Z", "2026-07-13T00:00:00.000900Z")
        saveEnded(noteId, "2026-07-13T00:01:00Z", "2026-07-13T00:01:00.000900Z")

        val backwards = TranscriptionSession.create(noteId, null, Instant.parse("2026-07-13T00:02:30Z"))
        val startedAt = Instant.parse("2026-07-13T00:02:00Z")
        backwards.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        backwards.complete(startedAt.minusMillis(1))
        sessionJpaRepository.saveAndFlush(backwards)

        assertThat(backwards.endedAt).isEqualTo(startedAt)
        assertThat(sessionJpaRepository.sumEndedDurationMs(noteId)).isZero()
        assertThat(noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs).isZero()
    }

    /**
     * **다음 세션의 원점은 앞 세션의 소리 길이다.** 벽시계 60초 중 소리가 58.75초면 1.25초가
     * 소리 없는 자리로 남아, 전사와 합본이 서로는 맞아도 둘 다 소리와 어긋난다.
     * 조회(`NoteQueryDaoImpl`)도 같은 값을 말해야 새로고침에 시계가 안 튄다.
     */
    @Test
    fun `봉인된 세션은 캡처 길이로, 봉인 안 된 세션은 벽시계로 센다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        // 벽시계 60초, 캡처 58.75초
        saveEnded(noteId, "2026-07-13T00:00:00Z", "2026-07-13T00:01:00Z", captureSpanSamples = 940_000)
        // 봉인 전에 죽었다. 벽시계 30초
        saveEnded(noteId, "2026-07-13T00:02:00Z", "2026-07-13T00:02:30Z")
        // 적재가 꺼져 0 으로 봉인됐다. 벽시계 10초
        saveEnded(noteId, "2026-07-13T00:03:00Z", "2026-07-13T00:03:10Z", captureSpanSamples = 0)

        assertThat(sessionJpaRepository.sumEndedDurationMs(noteId)).isEqualTo(98_750)
        assertThat(noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs).isEqualTo(98_750)
    }

    /**
     * D-25 의 짝 검사. 원점(SQL)과 녹음 시간(`NoteQueryDaoImpl`)이 같은 규칙이어야 새로고침할 때 녹음 시계가
     * 뒤로 가지 않는다. 끊겨 닫힌 세션은 소리가 끊긴 뒤 리스가 식을 때까지가 그 세션의 길이다.
     */
    @Test
    fun `워치독이 닫은 세션은 리스가 식은 자리까지를 원점과 녹음 시간에 똑같이 센다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val startedAt = Instant.parse("2026-07-13T00:00:00Z")
        val abandoned = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(60))
        abandoned.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        // 소리 50초. 마지막 리스 갱신이 75초라 90초에 식었고, 워치독은 150초에 닫았다
        abandoned.attach(null, startedAt.plusSeconds(75))
        abandoned.recordAudio(800_000, 800_000)
        abandoned.interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, startedAt.plusSeconds(150))
        sessionJpaRepository.saveAndFlush(abandoned)
        // 사람이 멈춘 세션은 그대로 소리 길이다. 벽시계 60초, 캡처 10초
        saveEnded(noteId, "2026-07-13T00:05:00Z", "2026-07-13T00:06:00Z", captureSpanSamples = 160_000)

        assertThat(sessionJpaRepository.sumEndedDurationMs(noteId)).isEqualTo(100_000)
        assertThat(noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs).isEqualTo(100_000)
    }

    @Test
    fun `저장하면 id 와 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val draft = ready(requireNotNull(fixtures.noteOnly().id))

        val saved = sessionJpaRepository.saveAndFlush(draft)

        assertThat(draft.id).isNull()
        assertThat(saved.id).hasSize(13)
        assertThat(saved.createdAt).isNotNull()
        assertThat(saved.updatedAt).isNotNull()
        assertThat(sessionJpaRepository.findById(requireNotNull(saved.id)).orElseThrow().noteId).isEqualTo(draft.noteId)
    }

    @Test
    fun `바꾼 모델은 저장해야 반영된다`() {
        val saved = sessionJpaRepository.saveAndFlush(ready(requireNotNull(fixtures.noteOnly().id)))
        val sessionId = requireNotNull(saved.id)
        val loaded = sessionJpaRepository.findById(sessionId).orElseThrow()

        loaded.activate(
            Instant.parse("2026-07-13T00:00:30Z"),
            0,
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.READY)
        sessionJpaRepository.saveAndFlush(loaded)
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    private fun saveEnded(noteId: String, startedAt: String, endedAt: String, captureSpanSamples: Long? = null) {
        val session = TranscriptionSession.create(noteId, null, Instant.parse(endedAt).plusSeconds(60))
        session.activate(Instant.parse(startedAt), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        captureSpanSamples?.let { session.recordAudio(0, it) }
        session.complete(Instant.parse(endedAt))
        sessionJpaRepository.saveAndFlush(session)
    }

    private fun ready(noteId: String): TranscriptionSession = TranscriptionSession.create(
        noteId,
        null,
        Instant.parse("2026-07-13T00:01:00Z"),
    )
}
