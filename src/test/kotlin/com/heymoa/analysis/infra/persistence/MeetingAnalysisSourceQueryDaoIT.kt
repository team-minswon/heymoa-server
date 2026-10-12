package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisSourceQueryDao
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration

class MeetingAnalysisSourceQueryDaoIT(
    private val dao: MeetingAnalysisSourceQueryDao,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val segments: TranscriptSegmentRepository,
    @Qualifier("taskScheduler") private val taskScheduler: ThreadPoolTaskScheduler,
    private val entityManagerFactory: EntityManagerFactory,
    private val fixtures: Fixtures,
    private val agendas: AgendaRepository,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    /** 실행 상태는 변경 수로 갈린다. 실행마다 변경 수를 따로 물으면 질의 수가 실행 수를 따라간다. */
    @Test
    fun `실행이 다섯이어도 변경 수를 실행마다 따로 묻지 않는다`() {
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        fun queriesToRead(runCount: Int): Long {
            val noteId = runs(runCount)
            awaitKicks()
            val before = statistics.queryExecutionCount
            val runs = dao.findByNoteId(noteId).runs
            val queries = statistics.queryExecutionCount - before
            assertThat(runs.map { it.status }).containsExactlyElementsOf(
                (1..runCount).map {
                    if (it % 2 ==
                        1
                    ) {
                        TranscriptAnalysisRunStatus.PARTIAL_RECORDED
                    } else {
                        TranscriptAnalysisRunStatus.REJECTED_OUTPUT
                    }
                },
            )
            return queries
        }

        assertThat(queriesToRead(5)).isEqualTo(queriesToRead(1))
    }

    @Test
    fun `분석 입력의 안건은 회의 중 확정이 만든 안건까지 정본 순서로 싣는다`() {
        val f = fixtures.memberWithNote()
        val written = TransactionTemplate(transactionManager).execute {
            agendas.replaceAll(
                f.noteId,
                listOf(
                    Agenda(null, f.noteId, "배포", false, emptyList()),
                    Agenda(null, f.noteId, "채용", false, emptyList()),
                ),
                1,
            )
        }.orEmpty()

        val inputs = dao.findByNoteId(f.noteId).agendas

        assertThat(inputs.map { it.agendaId to it.content })
            .containsExactlyElementsOf(written.map { requireNotNull(it.id) to it.title })
    }

    /** 홀수 실행은 변경 하나와 누락, 짝수 실행은 누락만. 변경 수를 잘못 세면 상태가 뒤바뀐다. */
    private fun runs(count: Int): String {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        for (sequence in 1..count) {
            val segment = segments.save(TranscriptSegment.create(session, f.noteId, sequence.toLong(), "발화", 0, 1_000))
            val deltas = if (sequence % 2 == 1) {
                val citation = Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")
                listOf(
                    ProposalDelta(
                        CreateOperation,
                        null,
                        ProposalKind.DECISION,
                        "내용",
                        emptyList(),
                        listOf(citation),
                        "{}",
                        "{}",
                    ),
                )
            } else {
                emptyList()
            }
            apply(
                ApplyTranscriptAnalysisRunCommand(
                    f.noteId,
                    TSID.Factory.getTsid().toString(),
                    sequence.toLong(),
                    sequence.toLong(),
                    deltas,
                    listOf(TranscriptAnalysisDropReason.SCHEMA_INVALID),
                ),
            )
        }
        return f.noteId
    }

    /** apply 커밋 직후 발행 kick 이 스케줄러 풀에서 돈다. 그 질의가 셈에 섞이지 않게 풀이 비길 기다린다. */
    private fun awaitKicks() = await().atMost(Duration.ofSeconds(10)).until {
        taskScheduler.scheduledThreadPoolExecutor.let { it.activeCount == 0 && it.queue.isEmpty() }
    }
}
