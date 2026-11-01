package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 접수만 되고 종결되지 않은 run 을 닫는 워치독. 경합은 노트 행 잠금을 쥔 트랜잭션 뒤에 작업을 실제로 줄 세워(`pg_stat_activity` 로
 * 대기 확인) 순서를 만든다. PostgreSQL 의 행 잠금 대기는 먼저 선 쪽이 먼저 얻는다.
 */
class RejectAbandonedTranscriptAnalysisRunsServiceIT(
    private val startRun: StartTranscriptAnalysisRunHandler,
    private val applyRun: ApplyTranscriptAnalysisRunHandler,
    private val rejectRun: RejectTranscriptAnalysisRunHandler,
    private val runs: TranscriptAnalysisRunRepository,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val properties: AnalysisProperties,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `저장된 접수 시각에 상한을 더한 정각은 닫지 않고 그 뒤부터 닫는다`() {
        val run = openRun()
        val deadline = createdAt(run.runId).plus(properties.requestTimeout)

        assertThat(sweepAt(deadline)).isZero()
        assertThat(runs.findById(run.runId)?.completed).isFalse()

        // DB 시각 정밀도가 마이크로초라 그보다 작은 차이는 같은 시각이다
        assertThat(sweepAt(deadline.plusNanos(1_000))).isEqualTo(1)
        assertThat(
            runs.findById(run.runId)?.rejectionReason,
        ).isEqualTo(TranscriptAnalysisRejectReason.RUN_ABANDONED.name)
    }

    @Test
    fun `apply 가 먼저 노트를 잠그면 워치독은 그 종결을 보고 건너뛴다`() {
        val run = openRun()
        val late = createdAt(run.runId).plus(properties.requestTimeout).plusSeconds(1)

        val (applied, swept) = queueBehindNoteLock(run.noteId, { applyRun(run) }, { sweepAt(late) })

        assertThat(applied.get(10, TimeUnit.SECONDS).status).isEqualTo(TranscriptAnalysisRunStatus.APPLIED)
        assertThat(swept.get(10, TimeUnit.SECONDS)).isZero()
        val stored = requireNotNull(runs.findById(run.runId))
        assertThat(stored.completed).isTrue()
        assertThat(stored.rejectionReason).isNull()
    }

    @Test
    fun `워치독이 먼저 노트를 잠그면 늦게 온 apply 는 같은 사유로 거절된다`() {
        val run = openRun()
        val late = createdAt(run.runId).plus(properties.requestTimeout).plusSeconds(1)

        val (swept, applied) = queueBehindNoteLock(run.noteId, { sweepAt(late) }, { runCatching { applyRun(run) } })

        assertThat(swept.get(10, TimeUnit.SECONDS)).isEqualTo(1)
        val failure = applied.get(10, TimeUnit.SECONDS).exceptionOrNull()
        assertThat(failure).isInstanceOfSatisfying(TranscriptAnalysisApplyInvalidException::class.java) {
            assertThat(it.reason).isEqualTo(TranscriptAnalysisRejectReason.RUN_ABANDONED.name)
        }
        assertThat(
            runs.findById(run.runId)?.rejectionReason,
        ).isEqualTo(TranscriptAnalysisRejectReason.RUN_ABANDONED.name)
    }

    @Test
    fun `워치독 둘이 같은 후보를 읽어도 한 번만 닫는다`() {
        val run = openRun()
        val late = createdAt(run.runId).plus(properties.requestTimeout).plusSeconds(1)

        val (first, second) = queueBehindNoteLock(run.noteId, { sweepAt(late) }, { sweepAt(late) })

        assertThat(first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS)).isEqualTo(1)
        val completionOrders = jdbc.queryForList(
            "SELECT completion_order FROM transcript_analysis_runs WHERE note_id = ?",
            Long::class.java,
            run.noteId,
        )
        assertThat(completionOrders).containsExactly(1L)
    }

    /** 노트 하나에 발화 1번과 그 구간의 접수만 된 run. */
    private fun openRun(): ApplyTranscriptAnalysisRunCommand {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))
        val command = ApplyTranscriptAnalysisRunCommand(
            f.noteId,
            TSID.Factory.getTsid().toString(),
            1,
            1,
            emptyList(),
            emptyList(),
        )
        startRun(command)
        return command
    }

    private fun createdAt(runId: String): Instant = requireNotNull(
        jdbc.queryForObject(
            "SELECT created_at FROM transcript_analysis_runs WHERE id = ?",
            Timestamp::class.java,
            runId,
        ),
    ).toInstant()

    private fun sweepAt(now: Instant): Int =
        RejectAbandonedTranscriptAnalysisRunsService(runs, rejectRun, properties, Clock.fixed(now, ZoneOffset.UTC))()

    /**
     * 노트 행을 잠근 트랜잭션 뒤에 [first] 를, 그것이 잠금 대기에 들어간 것을 본 뒤 [second] 를 줄 세우고 커밋한다.
     * [first] 가 먼저 잠금을 얻는다.
     */
    private fun <A, B> queueBehindNoteLock(
        noteId: String,
        first: () -> A,
        second: () -> B,
    ): Pair<Future<A>, Future<B>> {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = requireNotNull(
                TransactionTemplate(transactionManager).execute {
                    notes.findByIdForUpdate(noteId)
                    val holder = backendPid(jdbc)
                    val a = pool.submit(Callable { first() })
                    awaitLockWaiters(jdbc, holder, 1)
                    val b = pool.submit(Callable { second() })
                    awaitLockWaiters(jdbc, holder, 2)
                    a to b
                },
            )
            futures.first.get(10, TimeUnit.SECONDS)
            futures.second.get(10, TimeUnit.SECONDS)
            return futures
        } finally {
            pool.shutdownNow()
        }
    }
}
