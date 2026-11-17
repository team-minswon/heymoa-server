package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.domain.DiarizationJob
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

// 업체는 결과를 24시간만 보존합니다. 웹훅이 새면 그 안에 조회로 주워 옵니다.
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
        failUnsubmittedPastDeadline(now)
        if (!properties.pyannote.enabled) return
        failStaleSubmitting(now)
        val stale = jobRepository.findStaleSubmitted(now.minus(properties.watchdog.pollAfter), BATCH_SIZE)
        if (stale.isEmpty()) return

        log.info("화자 분리 결과 조회 시작: count={}", stale.size)
        stale.forEach { job ->
            val jobId = job.id ?: return@forEach
            val providerJobId = job.providerJobId ?: return@forEach
            val submittedAt = job.submittedAt ?: return@forEach

            if (Duration.between(submittedAt, now) > properties.watchdog.resultTtl) {
                log.warn(
                    "화자 분리 잡 실패 마감 완료: jobId={}, providerJobId={}, reason=result_expired",
                    jobId,
                    providerJobId,
                )
                state.concludeFailed(jobId, "업체 결과 보존 기간(24시간)을 넘겼습니다.", failureCode = "stale")
                return@forEach
            }

            runCatching {
                api.fetchJobRaw(providerJobId).let { raw ->
                    objectMapper.readValue(raw, DiarizationApiResult::class.java) to
                        raw
                }
            }
                .onFailure { failure ->
                    if (failure is CallNotPermittedException) {
                        log.warn("화자 분리 조회 건너뜀: target={}, reason=circuit_open", failure.causingCircuitBreakerName)
                        return
                    }
                    log.warn(
                        "화자 분리 결과 조회 실패: providerJobId={}, exception={}, status={}",
                        providerJobId,
                        failure.javaClass.simpleName,
                        (failure as? RestClientResponseException)?.statusCode?.value(),
                    )
                }
                .onSuccess { (result, raw) ->
                    if (result.isTerminal()) {
                        withLogContext(LogContext.NOTE_ID to job.noteId) {
                            receiveDiarizationResult.receive(result, raw, DiarizationJob.ORIGIN_POLL)
                        }
                    }
                }
        }
    }

    private fun failStaleSubmitting(now: Instant) {
        jobRepository.findStaleSubmittingIds(now, BATCH_SIZE).forEach { jobId ->
            if (state.failStaleSubmitting(jobId, now)) {
                log.error("업체 제출 도중 작업자가 끊겨 다시 내지 않고 실패로 마감합니다: jobId={}", jobId)
            }
        }
    }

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
        const val BATCH_SIZE = 20
    }
}
