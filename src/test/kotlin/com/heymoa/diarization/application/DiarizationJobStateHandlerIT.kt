package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * **`SKIP LOCKED` 가 있어야** 서버 두 대가 같은 잡을 안 집는다. 그리고 **만료된 lease 를
 * 다시 집는 조건이 재개 경로다** — 죽은 서버의 잡이 여기로 돌아온다.
 */
class DiarizationJobStateHandlerIT(
    private val handler: DiarizationJobStateHandler,
    private val jobRepository: DiarizationJobRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    private fun readyJob(): DiarizationJob =
        jobRepository.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))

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
    }
}
