package com.heymoa.transcription.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TranscriptSegmentRepositoryIT(
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /** 순번은 노트마다 0 부터라 다른 노트에도 같은 순번이 있다. 노트를 같이 받는 것이 신뢰 경계다. */
    @Test
    fun `순번으로 찾으면 그 노트의 발화만 나오고 빈 순번이면 비어 있다`() {
        val f = fixtures.memberWithNote()
        val other = requireNotNull(fixtures.note(f.project).id)
        val mySession = requireNotNull(fixtures.session(f.noteId).id)
        val mine = save(mySession, f.noteId, 1, 1_000)
        save(mySession, f.noteId, 2, 2_000)
        save(requireNotNull(fixtures.session(other).id), other, 1, 1_000)

        val found = segments.findAllByNoteIdAndSequenceIn(f.noteId, listOf(1L))

        assertThat(found.map { it.id }).containsExactly(mine)
        assertThat(segments.findAllByNoteIdAndSequenceIn(f.noteId, emptyList())).isEmpty()
    }

    private fun save(session: String, noteId: String, sequence: Long, at: Long): String =
        requireNotNull(segments.save(TranscriptSegment.create(session, noteId, sequence, "발언", at, at + 5)).id)
}
