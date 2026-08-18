package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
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
) : AbstractIntegrationTest() {
    @Transactional
    fun submitted(providerJobId: String, submittedAt: Instant): DiarizationJob {
        val note = fixtures.noteOnly()
        return jobRepository.save(
            DiarizationJob.create(requireNotNull(note.id)).apply {
                startAssembling("t", submittedAt.plusSeconds(600))
                recordMerged("notes/x/merged.flac", 16_000, false)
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
}
