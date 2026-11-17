package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.DiarizationProperties
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 결과가 안 온 잡을 **조회로 주워 온다** (APP-419).
 *
 * webhook 은 샌다 — 네트워크가 끊기고, 배포 중에 우리가 안 받고, 업체가 재전송을 포기한다.
 * 그때 남는 유일한 길이 `provider_job_id` 로 물어보는 것이고, **업체의 결과 보존이 24시간**이라
 * 그 안에 주워 와야 한다.
 *
 * ⚠️ **「확인 대기」 체류는 지연 지표에서 뺀다.** 사람을 기다리는 상태라, 안 그러면
 * 사용자가 안 들어온 회의가 전부 장애로 잡힌다.
 */
@Service
class RecoverStaleDiarizationJobsService(
    private val jobRepository: DiarizationJobRepository,
    private val receiveDiarizationResult: ReceiveDiarizationResultHandler,
    private val state: DiarizationJobStateHandler,
    private val api: DiarizationProviderPort,
    private val properties: DiarizationProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke() {
        val now = clock.instant()
        // 기능을 끈 뒤에도 돈다. 끄기 전에 만든 잡은 조립 작업자가 더 집지 않으므로 여기서만 끝난다
        failUnsubmittedPastDeadline(now)
        if (!properties.pyannote.enabled) return
        failStaleSubmitting(now)
        val stale = jobRepository.findStaleSubmitted(now.minus(properties.watchdog.pollAfter), BATCH_SIZE)
        if (stale.isEmpty()) return

        // **0 이 아니면 webhook 이 새고 있다는 신호다.** 관측에서 이 수를 본다
        log.info("화자 분리 결과 조회 시작: count={}", stale.size)
        stale.forEach { job ->
            val jobId = job.id ?: return@forEach
            val providerJobId = job.providerJobId ?: return@forEach
            val submittedAt = job.submittedAt ?: return@forEach

            // **보존 한도를 넘겼으면 물어봐야 소용없다.** 결과가 이미 지워졌다
            if (Duration.between(submittedAt, now) > properties.watchdog.resultTtl) {
                log.warn(
                    "화자 분리 잡 실패 마감 완료: jobId={}, providerJobId={}, reason=result_expired",
                    jobId,
                    providerJobId,
                )
                state.finish(jobId, DiarizationOutcome.FAILED, "업체 결과 보존 기간(24시간)을 넘겼습니다.", failureCode = "stale")
                return@forEach
            }

            runCatching {
                api.fetchJobRaw(providerJobId).let { raw ->
                    objectMapper.readValue(raw, DiarizationApiResult::class.java) to
                        raw
                }
            }
                .onFailure { failure ->
                    // **회로가 열렸으면 이번 주기를 통째로 접는다.** 남은 잡도 전부 같은 결과라
                    // 계속 돌면 ①예상된 실패에 스택트레이스를 최대 20벌 남기고(rule `logging`)
                    // ②차단기 창(10)을 워치독 혼자 갈아엎어 **사용자 요청의 판정을 밀어낸다.**
                    if (failure is CallNotPermittedException) {
                        log.warn("화자 분리 조회 건너뜀: target={}, reason=circuit_open", failure.causingCircuitBreakerName)
                        return
                    }
                    // 업체 응답 본문이 예외에 실려 온다. 스택 없이 예외 이름과 상태 코드만 남긴다
                    log.warn(
                        "화자 분리 결과 조회 실패: providerJobId={}, exception={}, status={}",
                        providerJobId,
                        failure.javaClass.simpleName,
                        (failure as? RestClientResponseException)?.statusCode?.value(),
                    )
                }
                .onSuccess { (result, raw) ->
                    // 아직 도는 중이면 다음 주기에 다시 본다
                    if (result.isTerminal()) {
                        withLogContext(LogContext.NOTE_ID to job.noteId) {
                            receiveDiarizationResult.receive(result, raw, DiarizationJob.ORIGIN_POLL)
                        }
                    }
                }
        }
    }

    /**
     * 제출 중([com.heymoa.diarization.domain.DiarizationStage.SUBMITTING])인 채 lease 가 만료된 잡. 작업자가 업체 호출 도중 죽었다.
     * 업체가 받았는지 모르므로 다시 내지 않고 실패로 마감한다 -- 받았다면 결과를 받을 곳이 없고 과금은 나가 사람이 봐야 한다.
     */
    private fun failStaleSubmitting(now: Instant) {
        jobRepository.findStaleSubmittingIds(now, BATCH_SIZE).forEach { jobId ->
            if (state.failStaleSubmitting(jobId, now)) {
                log.error("업체 제출 도중 작업자가 끊겨 다시 내지 않고 실패로 마감합니다: jobId={}", jobId)
            }
        }
    }

    /**
     * 업체에 내지 못한 채 [DiarizationProperties.WatchdogProperties.resultTtl] 을 넘긴 잡(조립 대기·조립 중). 제출한 잡이 결과를 하루
     * 안에 못 받으면 실패로 끝나는 것과 같은 하루를 잡 생성부터 센다 — 회의 확정이 화자 분리를 그보다 오래 기다리지 않는다.
     */
    private fun failUnsubmittedPastDeadline(now: Instant) {
        jobRepository.findUnsubmittedCreatedBeforeIds(
            now.minus(properties.watchdog.resultTtl),
            BATCH_SIZE,
        ).forEach { jobId ->
            if (state.failUnsubmitted(jobId)) {
                log.warn("화자 분리 잡 실패 마감 완료: jobId={}, reason=assembly_expired", jobId)
            }
        }
    }

    private companion object {
        /** 한 주기에 이만큼만. 밀린 잡이 많아도 스케줄러 스레드를 오래 붙잡지 않는다. */
        const val BATCH_SIZE = 20
    }
}
