package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.diarization.infra.persistence.DiarizationJobEntity
import com.heymoa.diarization.infra.persistence.DiarizationTurnEntity
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.infra.persistence.TranscriptSegmentEntity
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test

/**
 * 화자 패널을 만드는 자리. **사람이 보는 값이 무엇에서 나오는지**와, 그것을 만드느라
 * 얼마나 읽는지를 같이 본다 (APP-680). 대표 발화·상태 접기 같은 규칙은 [DiarizationViewHandlerTest] 가 본다.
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

    /** 대표 발화 고르기는 단위가 본다. 여기서는 projection 의 식별자·시각 열이 실제 행에서 오는지를 본다. */
    @Test
    fun `화자를 말한 시간이 긴 순서로 내려주고 대표는 실제 발화를 가리킨다`() {
        mapped(
            turns = listOf("A" to (0L to 1_000L), "B" to (1_000L to 5_000L)),
            segments = listOf("A" to (0L to 100L), "A" to (200L to 900L), "B" to (1_000L to 4_800L)),
        )

        val speakers = view.of(noteId).speakers

        assertThat(speakers.map { it.label }).containsExactly("B", "A")
        assertThat(speakers.map { it.speakingMs }).containsExactly(4_000L, 1_000L)
        assertThat(speakers.map { spanOf(it.representativeSegmentId) }).containsExactly(1_000L to 4_800L, 200L to 900L)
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
            assertThat(loaded(TranscriptSegmentEntity::class.java)).isEqualTo(0L)
            assertThat(loaded(DiarizationTurnEntity::class.java)).isEqualTo(0L)
            // 잡을 엔티티로 읽으면 화면이 안 쓰는 `raw_result`(최대 2MB)까지 딸려 온다 (APP-682)
            assertThat(loaded(DiarizationJobEntity::class.java)).isEqualTo(0L)
        } finally {
            statistics.isStatisticsEnabled = enabled
        }
    }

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

    private fun spanOf(segmentId: String): Pair<Long, Long> =
        segments.findAllByNoteIdOrderByStartedAtMs(noteId).single { it.id == segmentId }
            .let { it.startedAtMs to it.endedAtMs }

    private fun segment(sequence: Long, span: Pair<Long, Long>): TranscriptSegment =
        TranscriptSegment.create(sessionId, noteId, sequence, "발언 $sequence", span.first, span.second)
}
