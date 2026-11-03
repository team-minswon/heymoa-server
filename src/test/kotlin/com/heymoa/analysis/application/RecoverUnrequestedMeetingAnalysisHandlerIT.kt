package com.heymoa.analysis.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunHandler
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.StartTranscriptAnalysisRunHandler
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import ch.qos.logback.classic.Logger as LogbackLogger

class RecoverUnrequestedMeetingAnalysisHandlerIT(
    private val watch: MeetingAnalysisInputWatchRepository,
    private val input: CheckMeetingAnalysisInputHandler,
    private val autoRequest: RequestMeetingAnalysisHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val legacy: AnalysisJobQueryDao,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val startRun: StartTranscriptAnalysisRunHandler,
    private val completeRun: ApplyTranscriptAnalysisRunHandler,
    private val fixtures: Fixtures,
    private val analysisProperties: AnalysisProperties,
    private val transactionTemplate: TransactionTemplate,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val sweeper = sweeper()

    @Test
    fun `반영이 끝났는데 자동 요청 계기를 잃은 회의는 점검이 요청을 한 번만 만든다`() {
        val noteId = endedWithUtterance(Instant.now().minusSeconds(60))
        applyRun(noteId)
        assertThat(requests.findLatestByNoteId(noteId)).isNull()

        assertThat(sweeper.sweep(Instant.now())).isEqualTo(1)
        assertThat(sweeper.sweep(Instant.now())).isZero()

        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    @Test
    fun `두 인스턴스가 후보를 함께 고른 뒤 복구해도 요청은 하나다`() {
        val noteId = endedWithUtterance(Instant.now().minusSeconds(60))
        applyRun(noteId)
        val barrier = CyclicBarrier(2)
        val instances = (1..2).map { sweeper(watch = afterSelection { barrier.await(5, TimeUnit.SECONDS) }) }

        val swept = withoutSweepFailures { concurrently(instances) { it.sweep(Instant.now()) }.sum() }

        assertThat(swept).isEqualTo(1)
        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    @Test
    fun `자동 요청 유예 안이면 점검이 건드리지 않는다`() {
        val noteId = endedWithUtterance(Instant.now())
        applyRun(noteId)

        assertThat(sweeper.sweep(Instant.now())).isZero()
        assertThat(requests.findLatestByNoteId(noteId)).isNull()
    }

    @Test
    fun `준비 전 회의가 한 번에 보는 수를 채워도 다음 tick 에 뒤의 회의를 복구한다`() {
        endedWithUtterance(Instant.now().minusSeconds(120))
        val ready = endedWithUtterance(Instant.now().minusSeconds(60))
        applyRun(ready)
        val oneAtATime = sweeper(batchSize = 1)

        assertThat(oneAtATime.sweep(Instant.now())).isZero()
        assertThat(oneAtATime.sweep(Instant.now())).isEqualTo(1)

        assertThat(requests.findIdsByNoteId(ready)).hasSize(1)
    }

    @Test
    fun `종료 뒤 상한이 지나도 입력이 준비되지 않으면 두 인스턴스가 함께 봐도 한 번만 알린다`() {
        val noteId = endedWithUtterance(overdue())
        val barrier = CyclicBarrier(2)
        val instances = (1..2).map { sweeper(watch = afterSelection { barrier.await(5, TimeUnit.SECONDS) }) }

        val swept = withoutSweepFailures { concurrently(instances) { it.sweep(Instant.now()) }.sum() }

        assertThat(swept).isEqualTo(1)
        assertThat(sweeper.sweep(Instant.now())).isZero()

        assertThat(reportCount(noteId)).isEqualTo(1)
        assertThat(requests.findLatestByNoteId(noteId)).isNull()
    }

    @Test
    fun `준비 전으로 읽은 뒤 알리기 전에 반영과 요청이 커밋되면 알리지 않는다`() {
        val noteId = endedWithUtterance(overdue())
        val racing = sweeper(
            notes = beforeLock {
                applyRun(noteId)
                requireNotNull(autoRequest.request(noteId))
            },
        )

        assertThat(racing.sweep(Instant.now())).isZero()

        assertThat(reportCount(noteId)).isZero()
        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    @Test
    fun `뒤로 새 후보가 tick 마다 생겨도 바퀴가 끝나 앞에서 준비된 회의를 복구한다`() {
        val start = Instant.now()
        val earlier = endedWithUtterance(start.minus(Duration.ofMinutes(10)))
        val oneAtATime = sweeper(batchSize = 1)
        assertThat(oneAtATime.sweep(start)).isZero()
        applyRun(earlier)

        // 매 tick 직전에 그 tick 기준으로 유예가 지난 새 후보(준비 전)가 하나씩 생긴다
        val recovered = (1L..3L).sumOf { minute ->
            val tick = start.plus(Duration.ofMinutes(minute))
            endedWithUtterance(tick.minusSeconds(30))
            oneAtATime.sweep(tick)
        }

        assertThat(recovered).isEqualTo(1)
        assertThat(requests.findIdsByNoteId(earlier)).hasSize(1)
    }

    /** 반영 적용은 노트를 FOR UPDATE 로 잡는다. 알리려는 FOR SHARE 가 그 뒤에 줄 섰다가, 커밋된 반영을 보고 알리지 않아야 한다. */
    @Test
    fun `알리려는 잠금이 반영 커밋을 기다렸으면 준비된 것을 보고 알리지 않는다`() {
        val noteId = endedWithUtterance(overdue())
        // 접수는 따로 커밋된다(REQUIRES_NEW). 도는 반영도 준비 전이라 점검은 알리는 쪽으로 간다
        val command =
            ApplyTranscriptAnalysisRunCommand(noteId, TSID.Factory.getTsid().toString(), 1, 1, emptyList(), emptyList())
        startRun(command)
        val swept = AtomicInteger(-1)

        withoutSweepFailures {
            commitBehind(
                transactionManager,
                held = { completeRun(command) },
                blocked = { swept.set(sweeper.sweep(Instant.now())) },
                beforeCommit = { awaitLockWaiters(jdbc, backendPid(jdbc)) },
            )
        }

        assertThat(swept.get()).isZero()
        assertThat(reportCount(noteId)).isZero()
    }

    @Test
    fun `준비 전으로 읽은 뒤 알리기 전에 노트가 지워지면 알리지 않는다`() {
        val noteId = endedWithUtterance(overdue())
        val racing = sweeper(notes = beforeLock { jdbc.update("DELETE FROM notes WHERE id = ?", noteId) })

        assertThat(racing.sweep(Instant.now())).isZero()
        assertThat(reportCount(noteId)).isZero()
    }

    @Test
    fun `상한 전이면 준비 전이어도 알리지 않는다`() {
        val noteId = endedWithUtterance(Instant.now().minus(Duration.ofMinutes(1)))

        assertThat(sweeper.sweep(Instant.now())).isZero()
        assertThat(reportCount(noteId)).isZero()
    }

    @Test
    fun `알린 뒤 입력이 준비되면 점검이 요청을 만든다`() {
        val noteId = endedWithUtterance(overdue())
        assertThat(sweeper.sweep(Instant.now())).isEqualTo(1)

        applyRun(noteId)

        assertThat(sweeper.sweep(Instant.now())).isEqualTo(1)
        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    // 테스트 프로필은 자동 요청을 끈다. 그래서 반영 완료 계기가 요청을 만들지 않는 것이 곧 「계기를 잃은」 상태다
    private fun sweeper(
        watch: MeetingAnalysisInputWatchRepository = this.watch,
        notes: NoteRepository = this.notes,
        batchSize: Int = 100,
    ) = RecoverUnrequestedMeetingAnalysisHandler(
        watch,
        input,
        autoRequest,
        notes,
        requests,
        legacy,
        analysisProperties.copy(autoRequest = true),
        transactionTemplate,
        batchSize,
    )

    /** 후보를 고른 직후 [hook] 을 부른다. 두 인스턴스를 경합 지점(고른 뒤 각자 처리)까지 함께 데려간다. */
    private fun afterSelection(hook: () -> Unit) = object : MeetingAnalysisInputWatchRepository by watch {
        override fun findUnrequestedEnded(
            endedAfter: Instant,
            endedBefore: Instant,
            after: MeetingAnalysisInputWatchRepository.UnrequestedMeeting?,
            limit: Int,
        ) = watch.findUnrequestedEnded(endedAfter, endedBefore, after, limit).also { hook() }
    }

    /** 알리기 위한 잠금 직전에 다른 스레드에서 [hook] 을 커밋한다. 점검의 트랜잭션에 섞이지 않게 따로 돌린다. */
    private fun beforeLock(hook: () -> Unit) = object : NoteRepository by notes {
        override fun lockAllForShare(ids: Collection<String>): Set<String> {
            val executor = Executors.newSingleThreadExecutor()
            try {
                executor.submit(hook).get(15, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
            }
            return notes.lockAllForShare(ids)
        }
    }

    /** 점검이 항목 실패를 삼키면 WARN 만 남는다. 경합 시험이 그 실패로 결과를 맞추지 않게 WARN 이 없음을 함께 본다. */
    private fun <T> withoutSweepFailures(block: () -> T): T {
        val logger = LoggerFactory.getLogger(RecoverUnrequestedMeetingAnalysisHandler::class.java) as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            return block().also {
                assertThat(appender.list.filter { it.level.isGreaterOrEqual(Level.WARN) && it.level != Level.ERROR })
                    .isEmpty()
            }
        } finally {
            logger.detachAppender(appender)
        }
    }

    private fun overdue(): Instant = Instant.now().minus(analysisProperties.requestTimeout).minusSeconds(60)

    private fun endedWithUtterance(endedAt: Instant): String {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(endedAt)
        notes.save(f.note)
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))
        return f.noteId
    }

    private fun applyRun(noteId: String) {
        val runId = TSID.Factory.getTsid().toString()
        apply(ApplyTranscriptAnalysisRunCommand(noteId, runId, 1, 1, emptyList(), emptyList()))
    }

    private fun reportCount(noteId: String): Int = requireNotNull(
        jdbc.queryForObject(
            "SELECT count(*) FROM meeting_analysis_input_overdue_reports WHERE note_id = ?",
            Int::class.java,
            noteId,
        ),
    )

    private fun concurrently(
        instances: List<RecoverUnrequestedMeetingAnalysisHandler>,
        block: (RecoverUnrequestedMeetingAnalysisHandler) -> Int,
    ): List<Int> {
        val executor = Executors.newFixedThreadPool(instances.size)
        try {
            return instances.map { executor.submit<Int> { block(it) } }.map { it.get(15, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
    }
}
