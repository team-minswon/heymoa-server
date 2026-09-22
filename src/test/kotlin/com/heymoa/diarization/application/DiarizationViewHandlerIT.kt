package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test

/**
 * 화자 패널을 만드는 자리. **사람이 보는 값이 무엇에서 나오는지**와, 그것을 만드느라
 * 얼마나 읽는지를 같이 본다 (APP-680).
 */
class DiarizationViewHandlerIT(
    private val view: DiarizationViewHandler,
    private val jobs: DiarizationJobRepository,
    private val turns: DiarizationTurnRepository,
    private val segments: TranscriptSegmentRepository,
    private val assignments: SpeakerAssignmentRepository,
    private val fixtures: Fixtures,
    private val entityManagerFactory: EntityManagerFactory,
) : AbstractIntegrationTest() {
    private lateinit var noteId: String
    private lateinit var sessionId: String

    @Test
    fun `화자를 말한 시간이 긴 순서로 내려준다`() {
        mapped(
            turns = listOf("A" to (0L to 1_000L), "B" to (1_000L to 5_000L)),
            segments = listOf("A" to (0L to 900L), "B" to (1_000L to 4_800L)),
        )

        val speakers = view.of(noteId).speakers

        assertThat(speakers.map { it.label }).containsExactly("B", "A")
        assertThat(speakers.map { it.speakingMs }).containsExactly(4_000L, 1_000L)
    }

    @Test
    fun `대표 발화는 그 화자의 가장 긴 발화다`() {
        mapped(
            turns = listOf("A" to (0L to 9_000L)),
            segments = listOf("A" to (0L to 100L), "A" to (1_000L to 5_000L), "A" to (6_000L to 6_200L)),
        )

        val speaker = view.of(noteId).speakers.single()

        // 목소리를 기억 못 해도 말투로 짚을 수 있어야 해서 가장 긴 것을 고른다
        assertThat(speaker.segmentCount).isEqualTo(3)
        assertThat(spanOf(speaker.representativeSegmentId)).isEqualTo(1_000L to 5_000L)
    }

    @Test
    fun `화자가 안 붙은 발화는 안 센다`() {
        mapped(
            turns = listOf("A" to (0L to 1_000L)),
            segments = listOf("A" to (0L to 900L)),
            unlabeled = 2,
        )

        assertThat(view.of(noteId).speakers.single().segmentCount).isEqualTo(1)
    }

    /**
     * **화자 패널이 쓰는 값은 넷뿐이다** — 식별자·화자 딱지·시작·종료. 그런데 발화를 엔티티로
     * 읽으면 `text` 와 `tokens`(jsonb) 까지 딸려 와, 운영에서 SQL 144ms 뒤에 변환 177ms 를
     * 더 썼다 (APP-680).
     *
     * 그래서 **몇 번 질의했나**가 아니라 **엔티티로 만들었나**를 본다. 열을 다시 늘리면 빨개진다.
     */
    @Test
    fun `발화를 엔티티로 읽지 않는다`() {
        mapped(
            turns = listOf("A" to (0L to 1_000L)),
            segments = (1..5).map { "A" to (it * 1_000L to it * 1_000L + 500L) },
        )
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        statistics.clear()

        view.of(noteId)

        assertThat(statistics.getEntityStatistics(TranscriptSegment::class.java.name).loadCount).isEqualTo(0L)
    }

    private fun spanOf(segmentId: String): Pair<Long, Long> =
        segments.findAllByNoteIdOrderByStartedAtMs(noteId).single { it.id == segmentId }
            .let { it.startedAtMs to it.endedAtMs }

    /** 사람이 이름을 달 차례까지 간 노트 하나. [turns]·[segments] 는 `라벨 to (시작ms to 종료ms)`. */
    private fun mapped(
        turns: List<Pair<String, Pair<Long, Long>>>,
        segments: List<Pair<String, Pair<Long, Long>>>,
        unlabeled: Int = 0,
    ) {
        val f = fixtures.memberWithNote()
        noteId = f.noteId
        sessionId = requireNotNull(fixtures.session(noteId).id)

        val job = jobs.save(DiarizationJob.create(noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        val jobId = requireNotNull(job.id)
        this.turns.saveAll(
            turns.map { (label, span) -> DiarizationTurn.create(jobId, noteId, label, span.first, span.second) },
        )

        var sequence = 0L
        segments.forEach { (label, span) ->
            this.segments.save(segment(++sequence, span).apply { assignSpeaker(label) })
        }
        repeat(unlabeled) { this.segments.save(segment(++sequence, 50_000L to 50_100L)) }

        assignments.save(SpeakerAssignment.create(noteId, turns.first().first, null, f.userId))
    }

    private fun segment(sequence: Long, span: Pair<Long, Long>): TranscriptSegment =
        TranscriptSegment.create(sessionId, noteId, sequence, "발언 $sequence", span.first, span.second)
}
