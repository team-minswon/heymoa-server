package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * turn 을 발화에 붙인다 (APP-420).
 *
 * 겹침 규칙 자체는 `SpeakerOverlapTest` 가 순수하게 본다. **여기서 보는 것은 그 규칙이
 * 실제 행에 닿는가** — 조회 순서, 저장, 그리고 겹치는 것이 없을 때 안 붙는가다.
 */
class MapSpeakersToSegmentsHandlerIT(
    private val handler: MapSpeakersToSegmentsHandler,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var noteId: String
    private lateinit var jobId: String
    private lateinit var sessionId: String

    @Transactional
    fun prepare() {
        val note = fixtures.noteOnly()
        noteId = requireNotNull(note.id)
        jobId = requireNotNull(jobRepository.save(DiarizationJob.create(noteId)).id)
        // 매핑은 세션을 안 보지만 발화의 FK 가 실제 행을 요구한다
        sessionId = requireNotNull(
            sessionRepository.save(TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z"))).id,
        )
    }

    private fun segment(sequence: Long, start: Long, end: Long): TranscriptSegment = segmentRepository.save(
        TranscriptSegment.create(sessionId, noteId, sequence, "말했다", start, end),
    )

    private fun turn(label: String, start: Long, end: Long) {
        turnRepository.saveAll(listOf(DiarizationTurn.create(jobId, noteId, label, start, end)))
    }

    @Test
    fun `겹침이 가장 긴 화자를 발화에 붙인다`() {
        prepare()
        val first = segment(1, 0, 4_000)
        val second = segment(2, 5_000, 9_000)
        turn("A", 0, 3_000)
        turn("B", 5_000, 9_000)

        val mapped = handler.map(jobId, noteId)

        assertThat(mapped).isEqualTo(2)
        assertThat(reload(first).speakerLabel).isEqualTo("A")
        assertThat(reload(second).speakerLabel).isEqualTo("B")
    }

    @Test
    fun `겹치는 turn 이 없는 발화는 안 붙인다`() {
        // **비어 있는 것이 틀린 이름보다 낫다.** 가까운 화자를 끌어오지 않는다
        prepare()
        val orphan = segment(1, 0, 1_000)
        turn("A", 50_000, 60_000)

        val mapped = handler.map(jobId, noteId)

        assertThat(mapped).isZero()
        assertThat(reload(orphan).speakerLabel).isNull()
    }

    @Test
    fun `turn 이 하나도 없으면 아무것도 안 붙인다`() {
        prepare()
        val segment = segment(1, 0, 1_000)

        assertThat(handler.map(jobId, noteId)).isZero()
        assertThat(reload(segment).speakerLabel).isNull()
    }

    @Test
    fun `다시 붙이면 값이 갱신된다`() {
        // 재분석하면 turn 이 새로 오고 답이 달라질 수 있다. 사람이 붙인 이름은 여기가
        // 아니라 speaker_assignments 가 가지므로 덮어도 정정이 안 사라진다
        prepare()
        val segment = segment(1, 0, 4_000)
        turn("A", 0, 4_000)
        handler.map(jobId, noteId)

        turn("B", 0, 4_000)
        turn("B", 0, 4_000)
        handler.map(jobId, noteId)

        assertThat(reload(segment).speakerLabel).isEqualTo("B")
    }

    private fun reload(segment: TranscriptSegment): TranscriptSegment =
        segmentRepository.findAllByNoteIdOrderByStartedAtMs(noteId).first { it.id == segment.id }
}
