package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * APP-975. 화자 분리 잡의 임대와 잠금 건너뛰기를 SQL 에서 직접 고정한다. 서비스·핸들러 시험은
 * 같은 동작을 우연히 지나가지만, 조건 하나를 지우면 여기서 빨개진다.
 * 동작별로 어느 시험이 지키는지는 `docs/issues/APP-975-persistence-behavior-tests/plan.md` 의 표에 있다.
 */
class DiarizationJobPersistenceBehaviorIT(
    private val repository: DiarizationJobRepository,
    private val transactionTemplate: TransactionTemplate,
    private val jdbc: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val now = Instant.now()

    private fun readyJob(): String =
        requireNotNull(repository.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id))).id)

    /** 다른 인스턴스가 집은 채 커밋을 안 한 잡은 건너뛰고, 기다리지 않고 다음 잡을 집는다. */
    @Test
    fun `다른 트랜잭션이 쥔 잡은 건너뛰고 다음 잡을 바로 집는다`() {
        val first = readyJob()
        val second = readyJob()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val seen = transactionTemplate.execute {
                check(repository.claimNext("a", now, now.plusSeconds(60))?.id == first)
                executor.submit<String?> {
                    transactionTemplate.execute { repository.claimNext("b", now, now.plusSeconds(60))?.id }
                }.get(5, TimeUnit.SECONDS)
            }

            assertThat(seen).isEqualTo(second)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `먼저 만든 준비된 잡을 먼저 집는다`() {
        val newer = readyJob()
        val older = readyJob()
        jdbc.update(
            "UPDATE diarization_jobs SET created_at = ? WHERE id = ?",
            Timestamp.from(now.minusSeconds(600)),
            older,
        )

        val claimed = transactionTemplate.execute { repository.claimNext("a", now, now.plusSeconds(60))?.id }

        assertThat(claimed).isEqualTo(older)
        assertThat(newer).isNotEqualTo(older)
    }

    /** 조립 단계가 아닌 잡에는 owner 가 같아도 합본을 못 적는다. 제출한 잡의 합본을 덮으면 같은 잡을 다른 파일로 다시 낸다. */
    @Test
    fun `조립 중이 아닌 잡에는 owner 가 같아도 합본을 못 적는다`() {
        val id = readyJob()
        jdbc.update("UPDATE diarization_jobs SET stage = 'SUBMITTED', lease_owner = 'o' WHERE id = ?", id)

        assertThat(
            transactionTemplate.execute { repository.recordMerged(id, "o", "notes/x/merged.flac", 16_000, now) },
        ).isFalse()

        assertThat(requireNotNull(repository.findById(id)).mergedS3Key).isNull()
    }

    /** 이미 제출한 잡에 다시 제출을 적으면 `provider_job_id` 가 덮여 먼저 낸 잡의 결과를 영영 못 받는다. */
    @Test
    fun `이미 업체 잡 ID 가 있는 잡에는 owner 가 같아도 제출을 못 적는다`() {
        val id = readyJob()
        jdbc.update(
            "UPDATE diarization_jobs SET stage = 'ASSEMBLING', lease_owner = 'o', provider_job_id = 'p-first' WHERE id = ?",
            id,
        )

        assertThat(transactionTemplate.execute { repository.recordSubmitted(id, "o", "p-second", now) }).isFalse()

        val job = requireNotNull(repository.findById(id))
        assertThat(job.providerJobId).isEqualTo("p-first")
        assertThat(job.stage).isEqualTo(DiarizationStage.ASSEMBLING)
    }
}
