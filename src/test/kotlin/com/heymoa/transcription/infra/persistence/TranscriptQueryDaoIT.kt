package com.heymoa.transcription.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class TranscriptQueryDaoIT(
    private val transcriptQueryDao: TranscriptQueryDao,
    private val sessionJpaRepository: TranscriptionSessionStore,
    private val segmentJpaRepository: TranscriptSegmentStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `노트의 여러 세션 전사를 세션과 순서대로 조회한다`() {
        val project = fixtures.project(fixtures.workspace())
        val note = fixtures.note(project)
        val other = fixtures.note(project, "다른 회의")
        val firstSession = saveCompletedSession(requireNotNull(note.id), Instant.parse("2026-07-13T00:00:00Z"))
        val secondSession = saveCompletedSession(requireNotNull(note.id), Instant.parse("2026-07-13T00:01:00Z"))
        val otherSession = saveCompletedSession(requireNotNull(other.id), Instant.parse("2026-07-13T00:02:00Z"))
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(firstSession.id), firstSession.noteId, 2, "둘", 10, 20),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(firstSession.id), firstSession.noteId, 1, "하나", 0, 10),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(secondSession.id), secondSession.noteId, 3, "셋", 60_000, 60_010),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(otherSession.id), otherSession.noteId, 1, "제외", 0, 10),
        )

        val transcript = transcriptQueryDao.findAllByNoteId(requireNotNull(note.id))

        assertThat(transcript.map { it.text }).containsExactly("하나", "둘", "셋")
    }

    @Test
    fun `커서 뒤 발화만 돌려주고 같은 밀리초의 뒤엣것도 빠뜨리지 않는다`() {
        val project = fixtures.project(fixtures.workspace())
        val note = fixtures.note(project)
        val noteId = requireNotNull(note.id)
        val session = saveCompletedSession(noteId, Instant.parse("2026-07-13T00:00:00Z"))
        val sessionId = requireNotNull(session.id)
        listOf(
            Triple(1L, "하나", 0L),
            Triple(2L, "둘", 1_000L),
            Triple(3L, "셋", 1_000L),
            Triple(4L, "넷", 2_000L),
        ).forEach { (sequence, text, startedAtMs) ->
            segmentJpaRepository.saveAndFlush(
                TranscriptSegment.create(sessionId, noteId, sequence, text, startedAtMs, startedAtMs + 10),
            )
        }

        assertThat(transcriptQueryDao.findAfter(noteId, 1_000, 2).map { it.text })
            .containsExactly("셋", "넷")
        assertThat(transcriptQueryDao.findAfter(noteId, 0, 1).map { it.text })
            .containsExactly("둘", "셋", "넷")
        assertThat(transcriptQueryDao.findAfter(noteId, 2_000, 4)).isEmpty()
    }

    @Test
    fun `같은 시각이 쪽 경계와 세션 경계에 걸려도 전사를 중복 없이 끝까지 읽는다`() {
        val note = fixtures.note(fixtures.project(fixtures.workspace()))
        val noteId = requireNotNull(note.id)
        val first = saveCompletedSession(noteId, Instant.parse("2026-07-13T00:00:00Z"))
        val second = saveCompletedSession(noteId, Instant.parse("2026-07-13T00:01:00Z"))
        val times = listOf(0L, 1_000L, 1_000L, 1_000L, 2_000L)
        times.forEachIndexed { index, at ->
            val session = if (index < 2) first else second
            segmentJpaRepository.saveAndFlush(
                TranscriptSegment.create(requireNotNull(session.id), noteId, index + 1L, "발화 $index", at, at + 10),
            )
        }

        val expected = transcriptQueryDao.findAllByNoteId(noteId)
        val seen = mutableListOf<String>()
        var at = -1L
        var sequence = -1L
        repeat(4) {
            val page = transcriptQueryDao.findAfter(noteId, at, sequence, 2)
            seen += page.map { it.segmentId }
            page.lastOrNull()?.let {
                at = it.startedAtMs
                sequence = it.sequence
            }
        }

        assertThat(seen).containsExactlyElementsOf(expected.map { it.segmentId })
        assertThat(transcriptQueryDao.findAfter(noteId, 1_000, -1, 2).map { it.sequence })
            .containsExactly(2L, 3L)
    }

    @Test
    fun `세그먼트 id만 뽑을 때 다른 노트의 것은 섞이지 않는다`() {
        val project = fixtures.project(fixtures.workspace())
        val note = fixtures.note(project)
        val other = fixtures.note(project, "다른 회의")
        val session = saveCompletedSession(requireNotNull(note.id), Instant.parse("2026-07-13T00:00:00Z"))
        val otherSession = saveCompletedSession(requireNotNull(other.id), Instant.parse("2026-07-13T00:01:00Z"))
        val own = segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), session.noteId, 1, "하나", 0, 10),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(otherSession.id), otherSession.noteId, 1, "제외", 0, 10),
        )

        val ids = transcriptQueryDao.findSegmentIdsByNoteId(requireNotNull(note.id))

        assertThat(ids).containsExactly(requireNotNull(own.id))
    }

    private fun saveCompletedSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(60))
        session.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.complete(startedAt.plusSeconds(10))
        return sessionJpaRepository.saveAndFlush(session)
    }
}
