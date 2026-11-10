package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.StackLogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.support.mockserver.MockServers
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * **webhook 은 샌다.** 네트워크가 끊기고, 배포 중에 우리가 안 받고, 업체가 재전송을 포기한다.
 * 그때 남는 유일한 길이 `provider_job_id` 로 물어보는 것이다.
 */
class RecoverStaleDiarizationJobsServiceIT(
    private val recover: RecoverStaleDiarizationJobsService,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val circuitBreakers: CircuitBreakerRegistry,
    private val state: DiarizationJobStateHandler,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    /** 업체에 내기 전 잡. [owner] 를 주면 그 작업자가 lease 를 쥐고 조립 중이다. 생성 시각은 감사가 찍으므로 행을 고쳐 되돌린다. */
    private fun unsubmitted(createdAt: Instant, owner: String? = null): DiarizationJob {
        val note = fixtures.noteOnly()
        val job = jobRepository.save(
            DiarizationJob.create(requireNotNull(note.id)).apply {
                owner?.let { startAssembling(it, clock.instant().plus(Duration.ofMinutes(15))) }
            },
        )
        jdbcTemplate.update(
            "UPDATE diarization_jobs SET created_at = ? WHERE id = ?",
            Timestamp.from(createdAt),
            job.id,
        )
        return job
    }

    @Transactional
    fun submitted(providerJobId: String, submittedAt: Instant): DiarizationJob {
        val note = fixtures.noteOnly()
        return jobRepository.save(
            DiarizationJob.create(requireNotNull(note.id)).apply {
                recordSubmitted(providerJobId, submittedAt)
            },
        )
    }

    /**
     * 업체에 아무것도 안 갔나.
     *
     * **`requestCount` 를 쓰면 안 된다** — 서버가 클래스 사이에 공유돼 그 값이 JVM 전체
     * 누적이고, `MockServerResetExtension` 도 그것만은 못 비운다.
     */
    private fun noRequestArrived(): Boolean = MockServers.pyannote.takeRequest(100, TimeUnit.MILLISECONDS) == null

    private fun enqueue(body: String) {
        MockServers.pyannote.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body),
        )
    }

    @Test
    fun `webhook 이 안 와도 조회로 결과를 가져온다`() {
        // 제출한 지 오래됐다 — poll-after 를 넘겼다
        val job = submitted("p-recover", clock.instant().minus(Duration.ofHours(2)))
        enqueue("""{"jobId":"p-recover","status":"succeeded","output":{"diarization":[]}}""")

        recover()

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
        // 실제로 업체에 물어봤는지 — 응답만 enqueue 하고 넘어가면 본문 유실이 안 잡힌다
        val request = requireNotNull(MockServers.pyannote.takeRequest())
        assertThat(request.path).isEqualTo("/jobs/p-recover")
        assertThat(request.getHeader("Authorization")).startsWith("Bearer ")
    }

    @Test
    fun `조회로 주워 온 결과는 재조회 경로와 성공 종결로 한 번씩 센다`() {
        submitted("p-recover-metric", clock.instant().minus(Duration.ofHours(2)))
        enqueue("""{"jobId":"p-recover-metric","status":"succeeded","output":{"diarization":[]}}""")

        MeterCapture().use { capture ->
            recover()

            assertThat(capture.counter(DiarizationMetrics.RESULT_RECEIVED, "origin", "poll")).isEqualTo(1.0)
            assertThat(capture.counter(DiarizationMetrics.RESULT_RECEIVED, "origin", "webhook")).isEqualTo(0.0)
            assertThat(capture.counter(DiarizationMetrics.JOB_CONCLUDED, "outcome", "succeeded")).isEqualTo(1.0)
            assertThat(capture.counter(DiarizationMetrics.JOB_CONCLUDED, "outcome", "failed")).isEqualTo(0.0)
        }
        assertThat(requireNotNull(MockServers.pyannote.takeRequest()).path).isEqualTo("/jobs/p-recover-metric")
    }

    @Test
    fun `조회로 주워 온 결과도 원문을 남긴다`() {
        val job = submitted("p-recover-raw", clock.instant().minus(Duration.ofHours(2)))
        val body = """{"jobId":"p-recover-raw","status":"succeeded","warning":"w",""" +
            """"output":{"diarization":[],"exclusiveDiarization":[]}}"""
        enqueue(body)

        recover()

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.rawResult).contains("\"warning\"", "exclusiveDiarization")
        assertThat(reloaded.rawResultOrigin).isEqualTo("poll")
    }

    @Test
    fun `아직 도는 중이면 그대로 둔다`() {
        val job = submitted("p-running", clock.instant().minus(Duration.ofHours(2)))
        enqueue("""{"jobId":"p-running","status":"running"}""")

        recover()

        assertThat(jobRepository.findByNoteId(job.noteId)?.stage).isEqualTo(DiarizationStage.SUBMITTED)
    }

    @Test
    fun `제출한 지 얼마 안 됐으면 안 물어본다`() {
        // webhook 이 올 시간을 주지도 않고 조회하면 왕복만 늘고 과금이 는다
        val job = submitted("p-fresh", clock.instant())

        recover()

        assertThat(jobRepository.findByNoteId(job.noteId)?.stage).isEqualTo(DiarizationStage.SUBMITTED)
        assertThat(noRequestArrived()).isTrue()
    }

    /** 업체 호출 도중 작업자가 죽어 제출 중인 채 lease 가 만료됐다. 받았는지 모르므로 다시 내지 않고 실패로 마감한다(APP-1390). */
    @Test
    fun `제출 중인 채 lease 가 만료된 잡은 업체에 묻지 않고 실패로 마감한다`() {
        val job = jobRepository.save(
            DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)).apply {
                startAssembling("assembler-dead", clock.instant().minusSeconds(60))
                recordMerged("notes/x/merged.flac", 16_000, false)
                check(beginSubmit("assembler-dead"))
            },
        )

        recover()

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(noRequestArrived()).isTrue()
    }

    @Test
    fun `보존 한도를 넘기면 물어보지 않고 실패로 마감한다`() {
        // 결과가 이미 지워졌다. 물어봐야 소용없고, 그래도 확인 대기까지는 가야 한다
        val job = submitted("p-expired", clock.instant().minus(Duration.ofHours(30)))

        recover()

        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(noRequestArrived()).isTrue()
    }

    @Test
    fun `조회가 실패해도 업체 응답 본문은 로그에 안 남고 스택도 안 붙는다`() {
        val leak = "민감한응답본문"
        submitted("p-fail-log", clock.instant().minus(Duration.ofHours(2)))
        MockServers.pyannote.enqueue(MockResponse().setResponseCode(500).setBody(leak))

        StackLogCapture(RecoverStaleDiarizationJobsService::class).use { logs ->
            recover()

            val failures = logs.events.filter { it.formattedMessage.startsWith("화자 분리 결과 조회 실패") }
            assertThat(failures).hasSize(1)
            assertThat(failures.single().formattedMessage).contains("exception=").contains("status=500")
            assertThat(logs.rendered()).doesNotContain(leak)
            assertThat(failures.single().throwableProxy).isNull()
        }
    }

    /**
     * 회로가 열린 동안은 **남은 잡에 아무것도 안 보낸다.** 계속 돌면 잡마다 예상된 실패의
     * 스택트레이스를 남기고, 차단기 창을 워치독 혼자 갈아엎어 사용자 요청의 판정을 밀어낸다.
     * 잡은 마감하지 않는다 — 회로가 닫히면 다음 주기가 그대로 다시 본다.
     */
    @Test
    fun `회로가 열려 있으면 그 주기를 접고 남은 잡에 아무것도 안 보낸다`() {
        val first = submitted("p-blocked-1", clock.instant().minus(Duration.ofHours(2)))
        val second = submitted("p-blocked-2", clock.instant().minus(Duration.ofHours(2)))
        circuitBreakers.circuitBreaker("pyannote").transitionToOpenState()

        recover()

        assertThat(noRequestArrived()).isTrue()
        // **「아무것도 안 갔다」만으로는 접은 것과 안 접은 것이 구분이 안 된다** — 열린 회로는
        // 어차피 요청을 안 보낸다. 차단기에 부딪힌 횟수가 잡 수가 아니라 1 이어야 접은 것이다.
        assertThat(circuitBreakers.circuitBreaker("pyannote").metrics.numberOfNotPermittedCalls).isEqualTo(1)
        listOf(first, second).forEach { job ->
            assertThat(requireNotNull(jobRepository.findById(requireNotNull(job.id))).stage)
                .isEqualTo(DiarizationStage.SUBMITTED)
        }
    }

    @Test
    fun `조회로 받은 turn 이 회의 축으로 저장된다`() {
        val job = submitted("p-turns", clock.instant().minus(Duration.ofHours(2)))
        enqueue(
            """{"jobId":"p-turns","status":"succeeded","output":{"diarization":[
               {"speaker":"SPEAKER_00","start":0.0,"end":1.0}]}}""",
        )

        recover()

        // 합본 계획이 없어(조각 행이 없다) turn 을 못 만들지만 실패로 마감되면 안 된다 —
        // 조립 산출물과 조각 행이 어긋난 상태를 여기서 드러낸다
        val reloaded = requireNotNull(jobRepository.findByNoteId(job.noteId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(turnRepository.countByJobId(requireNotNull(job.id))).isZero()
    }

    @Test
    fun `업체에 내지 못한 채 시한을 넘긴 조립 대기 잡을 실패로 마감한다`() {
        val job = unsubmitted(clock.instant().minus(Duration.ofHours(25)))

        recover()

        val reloaded = requireNotNull(jobRepository.findById(requireNotNull(job.id)))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(noRequestArrived()).isTrue()
    }

    /** 조립 중인 작업자가 lease 를 쥐고 있어도 마감한다. 그 작업자의 늦은 기록·제출 시작은 주인·단계 조건에 걸려 아무것도 쓰지 않는다. */
    @Test
    fun `시한을 넘긴 조립 중 잡은 작업자가 lease 를 쥐고 있어도 마감하고 그 작업자는 제출하지 못한다`() {
        val owner = "assembler-held"
        val job = unsubmitted(clock.instant().minus(Duration.ofHours(25)), owner = owner)
        val jobId = requireNotNull(job.id)

        recover()

        val reloaded = requireNotNull(jobRepository.findById(jobId))
        assertThat(reloaded.stage).isEqualTo(DiarizationStage.AWAITING_REVIEW)
        assertThat(reloaded.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertThat(reloaded.leaseOwner).isNull()
        assertThat(state.recordMerged(jobId, owner, "merged/key", 16_000)).isFalse()
        assertThat(state.beginSubmit(jobId, owner)).isEqualTo(DiarizationJobStateHandler.SubmitStart.LEASE_LOST)
    }

    @Test
    fun `시한 안의 조립 대기·조립 중 잡은 그대로 둔다`() {
        val ready = unsubmitted(clock.instant().minus(Duration.ofHours(23)))
        val assembling = unsubmitted(clock.instant().minus(Duration.ofHours(23)), owner = "assembler-fresh")

        recover()

        assertThat(requireNotNull(jobRepository.findById(requireNotNull(ready.id))).stage)
            .isEqualTo(DiarizationStage.READY)
        assertThat(requireNotNull(jobRepository.findById(requireNotNull(assembling.id))).stage)
            .isEqualTo(DiarizationStage.ASSEMBLING)
    }
}
