package com.heymoa.transcription.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class TranscriptionSessionRepositoryIT(
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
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

    private fun saveEnded(noteId: String, startedAt: String, endedAt: String) {
        val session = TranscriptionSession.create(noteId, null, Instant.parse(endedAt).plusSeconds(60))
        session.activate(Instant.parse(startedAt), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.complete(Instant.parse(endedAt))
        sessionJpaRepository.saveAndFlush(session)
    }

    private fun ready(noteId: String): TranscriptionSession = TranscriptionSession.create(
        noteId,
        null,
        Instant.parse("2026-07-13T00:01:00Z"),
    )
}
