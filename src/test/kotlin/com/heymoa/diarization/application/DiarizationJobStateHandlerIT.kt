package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * **`SKIP LOCKED` 가 있어야** 서버 두 대가 같은 잡을 안 집는다. 그리고 **만료된 lease 를
 * 다시 집는 조건이 재개 경로다** — 죽은 서버의 잡이 여기로 돌아온다.
 */
class DiarizationJobStateHandlerIT(
    private val handler: DiarizationJobStateHandler,
    private val jobRepository: DiarizationJobRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private fun readyJob(): DiarizationJob =
        jobRepository.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))

    /** 시간을 앞당길 수 없으니 행을 직접 늙힌다. 도메인은 lease 를 되돌리는 길을 안 연다. */
    private fun expireLease(jobId: String) {
        jdbcTemplate.update(
            "UPDATE diarization_jobs SET lease_expires_at = ? WHERE id = ?",
            java.sql.Timestamp.from(clock.instant().minusSeconds(60)),
            jobId,
        )
    }

    @Test
    fun `두 스레드가 같은 잡을 안 집는다`() {
        readyJob()
        val pool = Executors.newFixedThreadPool(2)

        val claims = (1..2).map { pool.submit<DiarizationJobStateHandler.Claimed?> { handler.claim() } }
            .map { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()

        // 하나는 집고 하나는 빈손이어야 한다. 둘 다 집으면 같은 회의를 두 번 제출한다
        assertThat(claims.filterNotNull()).hasSize(1)
    }

    @Test
    fun `집은 잡은 조립중이 되고 lease 가 걸린다`() {
        val job = readyJob()

        val claimed = requireNotNull(handler.claim())

        assertThat(claimed.jobId).isEqualTo(job.id)
        val reloaded = requireNotNull(jobRepository.findById(claimed.jobId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.ASSEMBLING)
        assertThat(reloaded.leaseExpiresAt).isAfter(clock.instant())
        assertThat(reloaded.leaseOwner).startsWith("assembler-")
    }

    /**
     * **제출한 잡을 다시 집으면 같은 회의를 두 번 제출한다.**
     *
     * lease 는 15분이고 워치독이 물어보기 시작하는 것은 10분이다. 업체가 그 사이에 안
     * 끝내면(워치독은 「도는 중」이면 그대로 둔다) lease 가 만료되고, 그 잡이 조립 큐로
     * 돌아와 **다시 조립되고 다시 제출된다** — 과금이 두 배이고 `provider_job_id` 가
     * 덮여서 **먼저 보낸 잡의 결과는 영영 못 받는다.**
     */
    @Test
    fun `제출한 잡은 lease 가 만료돼도 다시 안 집힌다`() {
        val job = readyJob()
        val claimed = requireNotNull(handler.claim())
        handler.recordMerged(claimed.jobId, "notes/x/merged.flac", 16_000)
        handler.recordSubmitted(claimed.jobId, "p-already-submitted")
        expireLease(claimed.jobId)

        assertThat(handler.claim()).isNull()
        assertThat(jobRepository.findById(requireNotNull(job.id))?.providerJobId)
            .isEqualTo("p-already-submitted")
    }

    /**
     * **배포는 조립을 반드시 끊는다.** graceful shutdown 이 20초인데 조립은 몇 분이라
     * 「가끔」이 아니라 매번이다. 그때 그 잡이 돌아오는 길이 이 조건 하나뿐이라, 지우면
     * **배포 중에 조립하던 회의가 전부 영영 멈춘다** — 그리고 다른 테스트는 다 통과한다.
     */
    @Test
    fun `조립 중에 죽은 잡은 lease 가 만료되면 다시 집힌다`() {
        val job = readyJob()
        val first = requireNotNull(handler.claim())
        expireLease(first.jobId)

        val again = handler.claim()

        assertThat(again?.jobId).isEqualTo(job.id)
        val reloaded = requireNotNull(jobRepository.findById(requireNotNull(job.id)))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.ASSEMBLING)
        assertThat(reloaded.leaseExpiresAt).isAfter(clock.instant())
    }

    @Test
    fun `lease 가 살아 있는 동안은 다시 안 집힌다`() {
        readyJob()
        handler.claim()

        assertThat(handler.claim()).isNull()
    }

    @Test
    fun `확인 대기로 보내면 lease 를 놓는다`() {
        readyJob()
        val claimed = requireNotNull(handler.claim())

        handler.finish(claimed.jobId, DiarizationOutcome.SUCCEEDED)

        val reloaded = requireNotNull(jobRepository.findById(claimed.jobId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.leaseOwner).isNull()
        assertThat(reloaded.mappingResult).isNull()
    }

    @Test
    fun `처리 성공 저장과 경합한 늦은 실패가 성공과 출처를 덮지 않습니다`() {
        val job = readyJob()
        val jobId = requireNotNull(job.id)
        handler.recordSubmitted(jobId, "race-source")
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val failureStarted = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val success = pool.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    val current = requireNotNull(jobRepository.findByProviderJobIdForUpdate("race-source"))
                    current.completeMapping(emptyList(), Instant.now())
                    locked.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()
            val failure = pool.submit {
                failureStarted.countDown()
                handler.finish(jobId, DiarizationOutcome.FAILED, "늦은 실패")
            }
            assertThat(failureStarted.await(10, TimeUnit.SECONDS)).isTrue()
            assertThatThrownBy { failure.get(250, TimeUnit.MILLISECONDS) }.isInstanceOf(TimeoutException::class.java)
            release.countDown()
            success.get(10, TimeUnit.SECONDS)
            failure.get(10, TimeUnit.SECONDS)
            val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
            assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
            assertThat(reloaded.mappingResult).isEmpty()
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(10, TimeUnit.SECONDS))
        }
    }
}
