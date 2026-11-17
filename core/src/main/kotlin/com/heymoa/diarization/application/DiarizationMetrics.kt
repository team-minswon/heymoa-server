package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.shared.application.afterCommit
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

@Component
class DiarizationMetrics {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 사건에서 계열이 태어나면 Prometheus `increase()` 가 그 사건을 못 셉니다. 태그 조합마다 0 으로 미리 냅니다.
        listOf(SLO_MET, SLO_MISSED).forEach { claimed(it).increment(0.0) }
        DiarizationOutcome.entries.forEach { concluded(it).increment(0.0) }
        ORIGINS.forEach { received(it).increment(0.0) }
    }

    fun claimed(job: DiarizationJob, now: Instant) {
        val wait = job.waitSinceCreationIfNeverUpdated(now) ?: return
        afterCommit {
            registry.timer(JOB_CLAIM_WAIT).record(wait)
            claimed(if (wait <= CLAIM_SLO) SLO_MET else SLO_MISSED).increment()
        }
    }

    fun concluded(job: DiarizationJob) {
        val outcome = job.outcome ?: return
        afterCommit { concluded(outcome).increment() }
    }

    fun resultReceived(origin: String) = afterCommit {
        received(if (origin in ORIGINS) origin else ORIGIN_OTHER).increment()
    }

    private fun claimed(slo: String) = registry.counter(JOB_CLAIMED, "slo", slo)

    private fun concluded(outcome: DiarizationOutcome) =
        registry.counter(JOB_CONCLUDED, "outcome", outcome.name.lowercase())

    private fun received(origin: String) = registry.counter(RESULT_RECEIVED, "origin", origin)

    companion object {
        const val JOB_CLAIM_WAIT = "diarization.job.claim.wait"
        const val JOB_CLAIMED = "diarization.job.claimed"
        const val JOB_CONCLUDED = "diarization.job.concluded"
        const val RESULT_RECEIVED = "diarization.result.received"
        const val SLO_MET = "met"
        const val SLO_MISSED = "missed"
        const val ORIGIN_OTHER = "other"
        private val CLAIM_SLO: Duration = Duration.ofSeconds(15)
        private val ORIGINS = listOf(DiarizationJob.ORIGIN_WEBHOOK, DiarizationJob.ORIGIN_POLL, ORIGIN_OTHER)
    }
}
