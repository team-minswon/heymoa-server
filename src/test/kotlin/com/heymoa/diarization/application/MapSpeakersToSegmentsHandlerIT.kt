package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationSegmentMapping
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
            sessionRepository.save(TranscriptionSession.create(noteId, null, Instant.parse("2026-08-01T00:00:00Z"))).id,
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

        assertThat(mapped.mappedCount).isEqualTo(2)
        assertThat(mapped.segments).containsExactly(
            DiarizationSegmentMapping(requireNotNull(first.id), "A"),
            DiarizationSegmentMapping(requireNotNull(second.id), "B"),
        )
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

        assertThat(mapped.mappedCount).isZero()
        assertThat(mapped.segments).containsExactly(DiarizationSegmentMapping(requireNotNull(orphan.id), null))
        assertThat(reload(orphan).speakerLabel).isNull()
    }

    @Test
    fun `turn 이 하나도 없으면 아무것도 안 붙인다`() {
        prepare()
        val segment = segment(1, 0, 1_000)

        val result = handler.map(jobId, noteId)
        assertThat(result.mappedCount).isZero()
        assertThat(result.segments).containsExactly(DiarizationSegmentMapping(requireNotNull(segment.id), null))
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

    @Test
    fun `프레임 하나로 무너진 발화는 끝을 늘려서 본다`() {
        // 공급자가 프레임 하나만 정렬해 준 발화다. 폭이 60ms 인데 실제 발성은 훨씬 길다 —
        // 그 창 그대로 보면 5ms 차이로 turn 을 놓친다 (APP-478)
        prepare()
        val collapsed = segment(1, 401_100, 401_160)
        turn("D", 401_165, 401_645)

        assertThat(handler.map(jobId, noteId).mappedCount).isEqualTo(1)
        assertThat(reload(collapsed).speakerLabel).isEqualTo("D")
    }

    @Test
    fun `무너진 발화라도 다음 발화 너머까지는 안 본다`() {
        // 늘리는 것은 **이 발화의 끝을 모르기 때문**이지 옆 발화를 가져오려는 것이 아니다
        prepare()
        val collapsed = segment(1, 1_000, 1_060)
        segment(2, 1_200, 2_000)
        turn("A", 1_300, 1_400)

        assertThat(handler.map(jobId, noteId).mappedCount).isEqualTo(1)
        assertThat(reload(collapsed).speakerLabel).isNull()
    }

    @Test
    fun `그럴듯한 발화 길이를 넘어서면 안 붙인다`() {
        // 2 초 뒤에 시작하는 turn 은 같은 발화가 아니다. 무제한으로 끌어오면 15 초 뒤의
        // 화자를 「가장 가깝다」고 붙이게 된다
        prepare()
        val collapsed = segment(1, 1_000, 1_060)
        turn("A", 3_000, 4_000)

        assertThat(handler.map(jobId, noteId).mappedCount).isZero()
        assertThat(reload(collapsed).speakerLabel).isNull()
    }

    @Test
    fun `폭이 정상인 발화는 늘리지 않는다`() {
        prepare()
        val normal = segment(1, 1_000, 1_400)
        turn("A", 1_500, 2_000)

        assertThat(handler.map(jobId, noteId).mappedCount).isZero()
        assertThat(reload(normal).speakerLabel).isNull()
    }

    @Test
    fun `정확히 한계만큼 떨어진 turn 은 안 붙인다`() {
        // **경계는 열려 있다.** 늘린 끝과 turn 시작이 맞닿는 것은 겹침이 아니다 —
        // 닿는 것을 겹침으로 세면 인접한 화자가 서로의 문장을 가져간다
        prepare()
        val collapsed = segment(1, 1_000, 1_060)
        turn("A", 1_500, 2_000)

        assertThat(handler.map(jobId, noteId).mappedCount).isZero()
        assertThat(reload(collapsed).speakerLabel).isNull()
    }

    @Test
    fun `한계 안쪽이면 붙인다`() {
        prepare()
        val collapsed = segment(1, 1_000, 1_060)
        turn("A", 1_499, 2_000)

        assertThat(handler.map(jobId, noteId).mappedCount).isEqualTo(1)
        assertThat(reload(collapsed).speakerLabel).isEqualTo("A")
    }

    @Test
    fun `다음 발화가 이 발화보다 앞서 시작해도 창이 안 줄어든다`() {
        // 발화는 시작 순으로 오지만 **겹쳐 저장될 수 있다.** 그때 「다음 발화 시작」을 그대로
        // 쓰면 늘리려던 창이 오히려 **원래보다 짧아진다** — maxOf 가 그것을 막는다
        prepare()
        val collapsed = segment(1, 1_000, 1_060)
        segment(2, 1_020, 1_500)
        turn("A", 1_000, 1_060)

        assertThat(handler.map(jobId, noteId).mappedCount).isEqualTo(2)
        assertThat(reload(collapsed).speakerLabel).isEqualTo("A")
    }

    @Test
    fun `마지막 발화는 다음 발화 없이도 늘린다`() {
        // 뒤에 아무것도 없으면 경계가 한계값 하나뿐이다. 여기서 인덱스를 잘못 다루면
        // 마지막 발화만 조용히 안 늘어난다
        prepare()
        val last = segment(1, 1_000, 1_060)
        turn("A", 1_200, 1_400)

        assertThat(handler.map(jobId, noteId).mappedCount).isEqualTo(1)
        assertThat(reload(last).speakerLabel).isEqualTo("A")
    }

    private fun reload(segment: TranscriptSegment): TranscriptSegment =
        segmentRepository.findAllByNoteIdOrderByStartedAtMs(noteId).first { it.id == segment.id }
}
