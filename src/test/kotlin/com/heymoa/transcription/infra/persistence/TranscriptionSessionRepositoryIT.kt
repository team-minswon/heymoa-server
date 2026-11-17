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
        assertThat(noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs).isZero()
    }

    @Test
    fun `봉인된 세션은 캡처 길이로, 봉인 안 된 세션은 벽시계로 센다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        saveEnded(noteId, "2026-07-13T00:00:00Z", "2026-07-13T00:01:00Z", captureSpanSamples = 940_000)
        saveEnded(noteId, "2026-07-13T00:02:00Z", "2026-07-13T00:02:30Z", noteOffsetMs = 58_750)
        saveEnded(noteId, "2026-07-13T00:03:00Z", "2026-07-13T00:03:10Z", captureSpanSamples = 0, noteOffsetMs = 88_750)

        assertThat(noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs).isEqualTo(98_750)
    }

    @Test
    fun `워치독이 닫은 세션은 리스가 식은 자리까지를 녹음 시간에 센다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val startedAt = Instant.parse("2026-07-13T00:00:00Z")
        val abandoned = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(60))
        abandoned.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        abandoned.attach(null, startedAt.plusSeconds(75))
        abandoned.recordAudio(800_000, 800_000)
        abandoned.interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, startedAt.plusSeconds(150))
        sessionJpaRepository.saveAndFlush(abandoned)
        saveEnded(
            noteId,
            "2026-07-13T00:05:00Z",
            "2026-07-13T00:06:00Z",
            captureSpanSamples = 160_000,
            noteOffsetMs = 90_000,
        )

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

    private fun saveEnded(
        noteId: String,
        startedAt: String,
        endedAt: String,
        captureSpanSamples: Long? = null,
        noteOffsetMs: Long = 0,
    ) {
        val session = TranscriptionSession.create(noteId, null, Instant.parse(endedAt).plusSeconds(60))
        session.activate(
            Instant.parse(startedAt),
            noteOffsetMs,
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )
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
