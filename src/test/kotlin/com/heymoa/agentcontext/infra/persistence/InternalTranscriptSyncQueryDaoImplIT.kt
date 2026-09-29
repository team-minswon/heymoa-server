package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.InternalTranscriptSyncQueryDao
import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class InternalTranscriptSyncQueryDaoImplIT(
    private val dao: InternalTranscriptSyncQueryDao,
    private val notes: NoteJpaRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val window = Duration.ofMinutes(30)

    @Test
    fun `녹음 중인 회의와 막 끝난 회의를 마지막 발화 번호와 함께 준다`() {
        val recording = recording(sequences = listOf(3, 1, 2))
        val silent = recording(sequences = emptyList())
        val justEnded = ended(Instant.now().minus(Duration.ofMinutes(1)), sequences = listOf(1, 2))
        val longEnded = ended(Instant.now().minus(Duration.ofHours(2)), sequences = listOf(1))
        val paused = paused(sequences = listOf(1))

        val rows = dao.findActiveAndRecentlyEnded(window, emptyList())
        val found = rows.associateBy { it.noteId }

        assertThat(rows.map { it.noteId }).doesNotHaveDuplicates()
        assertThat(found[recording]).isEqualTo(InternalTranscriptUpdateProjection(recording, 3, false))
        assertThat(found[silent]).isEqualTo(InternalTranscriptUpdateProjection(silent, 0, false))
        assertThat(found[justEnded]).isEqualTo(InternalTranscriptUpdateProjection(justEnded, 2, true))
        assertThat(found).doesNotContainKeys(longEnded, paused)
    }

    @Test
    fun `회의 하나의 마지막 발화 번호는 목록과 같은 식으로 준다`() {
        val recording = recording(sequences = listOf(2, 5, 4))
        val silent = recording(sequences = emptyList())

        assertThat(dao.findUpdate(recording)).isEqualTo(InternalTranscriptUpdateProjection(recording, 5, false))
        assertThat(dao.findUpdate(silent)).isEqualTo(InternalTranscriptUpdateProjection(silent, 0, false))
        assertThat(dao.findUpdate("0000000000000")).isNull()
    }

    private fun recording(sequences: List<Int>): String = started(sequences) { }

    private fun paused(sequences: List<Int>): String = started(sequences) { it.pauseMeeting() }

    private fun ended(endedAt: Instant, sequences: List<Int>): String = started(sequences) { it.endMeeting(endedAt) }

    private fun started(sequences: List<Int>, then: (Note) -> Unit): String {
        val f = fixtures.memberWithNote()
        val note = notes.findById(f.noteId).orElseThrow()
        note.startMeetingBy(f.userId)
        then(note)
        notes.saveAndFlush(note)
        val session = requireNotNull(fixtures.session(f.noteId).id)
        sequences.forEach {
            segments.save(TranscriptSegment.create(session, f.noteId, it.toLong(), "발화", 0, 1_000))
        }
        return f.noteId
    }
}
