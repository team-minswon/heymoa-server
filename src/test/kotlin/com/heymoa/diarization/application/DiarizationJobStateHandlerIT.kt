package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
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
        val claim = { handler.claim() }

        val claims = runConcurrently(claim, claim).map { it.getOrThrow() }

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
        handler.recordMerged(claimed.jobId, claimed.owner, "notes/x/merged.flac", 16_000)
        handler.recordSubmitted(claimed.jobId, claimed.owner, "p-already-submitted")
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

    /**
     * 🔴 **단계를 안 되돌리면 이 검사만 빨개진다.** 집는 쿼리가
     * `stage = 'READY' OR (stage = 'ASSEMBLING' AND lease_expires_at < :now)` 인데 SQL 에서
     * `NULL < :now` 는 참이 아니라 UNKNOWN 이다 — `ASSEMBLING` 인 채로 만료 시각만 비우면
     * 두 갈래 어디에도 안 걸려, 「30초 뒤 다시 하자」로 놓은 잡이 **영원히** 안 집힌다.
     * 차단기가 제출을 막을 때마다 그 회의가 하나씩 죽는다.
     */
    @Test
    fun `놓은 lease 는 만료를 안 기다리고 바로 다시 집힌다`() {
        val job = readyJob()
        val claimed = requireNotNull(handler.claim())

        handler.releaseLease(claimed.jobId, claimed.owner)

        assertThat(handler.claim()?.jobId).isEqualTo(job.id)
    }

    /**
     * 조립이 lease 기간을 넘겨 **다른 인스턴스가 이미 다시 집은 뒤** 늦게 돌아온 작업자가
     * 놓으려 하면, 지우는 것은 남의 lease 다. 그러면 스케줄러가 또 집어 둘이 같은 합본을
     * 업체에 두 번 내고 과금이 두 번 나간다.
     */
    @Test
    fun `남이 다시 집은 잡의 lease 는 안 놓는다`() {
        readyJob()
        val first = requireNotNull(handler.claim())
        expireLease(first.jobId)
        val second = requireNotNull(handler.claim())

        handler.releaseLease(first.jobId, first.owner)

        val reloaded = requireNotNull(jobRepository.findById(first.jobId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.ASSEMBLING)
        assertThat(reloaded.leaseOwner).isEqualTo(second.owner)
    }

    /**
     * 조립이 lease 를 넘겨 다른 인스턴스가 다시 집은 뒤 늦게 돌아온 작업자가 제출까지 하면
     * 둘 다 업체에 낸다. 나중에 쓴 `provider_job_id` 가 이기면 먼저 낸 잡의 결과는 영영 못 받는다.
     */
    @Test
    fun `lease 를 잃은 작업자의 기록은 남이 집은 잡을 덮지 않는다`() {
        readyJob()
        val first = requireNotNull(handler.claim())
        expireLease(first.jobId)
        val second = requireNotNull(handler.claim())

        assertThat(handler.recordMerged(first.jobId, first.owner, "notes/x/first.flac", 16_000)).isFalse()
        assertThat(handler.recordSubmitted(first.jobId, first.owner, "p-first")).isFalse()

        val reloaded = requireNotNull(jobRepository.findById(first.jobId))
        assertThat(reloaded.providerJobId).isNull()
        assertThat(reloaded.mergedS3Key).isNull()
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.ASSEMBLING)
        assertThat(reloaded.leaseOwner).isEqualTo(second.owner)
    }

    /** 15분을 넘겨 남이 다시 집은 뒤 늦게 실패한 작업자가 새 작업자의 잡을 확인 대기로 바꾸면 정상 제출이 사라진다. */
    @Test
    fun `lease 를 잃은 작업자의 늦은 실패는 남이 집은 잡을 확인 대기로 안 바꾼다`() {
        readyJob()
        val first = requireNotNull(handler.claim())
        expireLease(first.jobId)
        val second = requireNotNull(handler.claim())

        handler.finish(first.jobId, DiarizationOutcome.FAILED, "늦은 실패", first.owner)

        val kept = requireNotNull(jobRepository.findById(first.jobId))
        assertThat(kept.stage).isEqualTo(DiarizationStage.ASSEMBLING)
        assertThat(kept.leaseOwner).isEqualTo(second.owner)
        assertThat(kept.outcome).isNull()

        handler.finish(first.jobId, DiarizationOutcome.FAILED, "현재 주인의 실패", second.owner)

        val finished = requireNotNull(jobRepository.findById(first.jobId))
        assertThat(finished.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(finished.outcome).isEqualTo(DiarizationOutcome.FAILED)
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
        val job = jobRepository.save(
            DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)).apply {
                recordSubmitted("race-source", clock.instant())
            },
        )
        val jobId = requireNotNull(job.id)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val failureStarted = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val success = pool.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    val current = requireNotNull(jobRepository.findByProviderJobIdForUpdate("race-source"))
                    current.completeMapping(emptyList(), Instant.now())
                    jobRepository.save(current)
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
            TransactionTemplate(transactionManager).executeWithoutResult {
                val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
                assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
                assertThat(reloaded.mappingResult).isEmpty()
            }
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(10, TimeUnit.SECONDS))
        }
    }
}
