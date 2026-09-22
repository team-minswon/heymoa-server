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

    /**
     * **동점이면 먼저 말한 것이 대표다.** 기존 조회는 `startedAtMs` 로 정렬돼 있어 동점에서
     * 먼저 말한 것이 뽑혔는데, projection 으로 옮기며 그 순서를 잃었다 (APP-680 codex 리뷰).
     *
     * ⚠️ **이 검사는 빨간 것을 못 보여 준다.** 결함이 「DB 가 주는 행 순서에 기댄다」라서,
     * 고치기 전에도 이 Postgres 가 마침 맞는 순서를 줘 초록이었다. 그래서 `ORDER BY` 를
     * 되살리는 대신 순위를 끝까지 매겨 **행 순서와 무관하게** 답이 정해지도록 고쳤다.
     */
    @Test
    fun `길이가 같으면 먼저 말한 발화가 대표다`() {
        mapped(
            turns = listOf("A" to (0L to 9_000L)),
            // 나중 것을 먼저 저장한다 -- 정렬이 없으면 이쪽이 뽑힌다
            segments = listOf("A" to (5_000L to 5_500L), "A" to (1_000L to 1_500L)),
        )

        val representative = view.of(noteId).speakers.single().representativeSegmentId

        assertThat(spanOf(representative)).isEqualTo(1_000L to 1_500L)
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
     * 읽으면 `text` 와 `tokens`(jsonb) 까지 딸려 온다 (APP-680).
     *
     * **이 검사가 지키는 것은 「엔티티로 안 만든다」 하나다.** projection 에 열을 다시 더해도
     * 적재 수는 0 이라 안 빨개진다 — 열 수를 지키려면 생성 SQL 을 되읽어야 하고 그건 거울이다
     * (rule `testing`). 엔티티 적재만으로도 영속성 컨텍스트 등록이 따라붙어 되돌릴 값이 있다.
     */
    @Test
    fun `읽는 것 셋을 엔티티로 만들지 않는다`() {
        mapped(
            turns = (1..3).map { "A" to (it * 2_000L to it * 2_000L + 900L) },
            segments = (1..5).map { "A" to (it * 1_000L to it * 1_000L + 500L) },
        )
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        // 켠 채로 두면 컨텍스트를 공유하는 뒤 검사들이 계속 계측 비용을 낸다
        val enabled = statistics.isStatisticsEnabled
        statistics.isStatisticsEnabled = true
        statistics.clear()

        try {
            view.of(noteId)

            fun loaded(type: Class<*>) = statistics.getEntityStatistics(type.name).loadCount
            assertThat(loaded(TranscriptSegment::class.java)).isEqualTo(0L)
            assertThat(loaded(DiarizationTurn::class.java)).isEqualTo(0L)
            // 잡을 엔티티로 읽으면 `@EntityGraph` 가 `mappings` 까지 끌고 와, 화면이 안 쓰는
            // collection 때문에 발화 수만큼 잡 행이 반복된다 (APP-682)
            assertThat(loaded(DiarizationJob::class.java)).isEqualTo(0L)
        } finally {
            statistics.isStatisticsEnabled = enabled
        }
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
