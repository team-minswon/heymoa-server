package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.hibernate.stat.Statistics
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 잡 행에는 업체 원문(`raw_result`, 최대 2MB)이 있어 매핑과 JOIN 하면 원문이 매핑 줄 수만큼 복제된다.
 * 운영에서 매핑 2,574줄짜리 회의 하나가 이 한 문장으로 17초·CPU 100%·JVM 정지를 냈다 (APP-744).
 */
class DiarizationJobJpaRepositoryIT(
    private val jobs: DiarizationJobRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val entityManagerFactory: EntityManagerFactory,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var noteId: String

    @BeforeEach
    fun mappedJobWithRawResult() {
        noteId = fixtures.memberWithNote().noteId
        val sessionId = requireNotNull(fixtures.session(noteId).id)
        val mappings = (1L..3L).map { sequence ->
            val segment = segments.save(
                TranscriptSegment.create(
                    sessionId,
                    noteId,
                    sequence,
                    "발언 $sequence",
                    sequence * 1_000,
                    sequence * 1_000 + 500,
                ),
            )
            DiarizationSegmentMapping(requireNotNull(segment.id), "A")
        }
        val at = Instant.parse("2026-09-01T00:00:00Z")
        jobs.save(
            DiarizationJob.create(noteId).apply {
                keepRawResult("""{"jobId":"p"}""", DiarizationJob.ORIGIN_WEBHOOK, at)
                completeMapping(mappings, at)
            },
        )
    }

    @Test
    fun `노트로 잡을 읽을 때 매핑을 같이 싣지 않는다`() {
        measuring { statistics ->
            assertThat(jobs.findByNoteId(noteId)).isNotNull()

            assertThat(statistics.getCollectionStatistics(MAPPINGS).loadCount).isZero()
            assertThat(statistics.prepareStatementCount).isEqualTo(1L)
        }
    }

    @Test
    fun `매핑이 필요하면 따로 한 문장으로 읽는다`() {
        measuring { statistics ->
            TransactionTemplate(transactionManager).executeWithoutResult {
                assertThat(jobs.findByNoteId(noteId)?.mappingResult).hasSize(3)
            }

            assertThat(statistics.prepareStatementCount).isEqualTo(2L)
        }
    }

    private fun measuring(block: (Statistics) -> Unit) {
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        val enabled = statistics.isStatisticsEnabled
        statistics.isStatisticsEnabled = true
        statistics.clear()
        try {
            block(statistics)
        } finally {
            statistics.isStatisticsEnabled = enabled
        }
    }

    private companion object {
        val MAPPINGS = "${DiarizationJobEntity::class.java.name}.mappings"
    }
}
