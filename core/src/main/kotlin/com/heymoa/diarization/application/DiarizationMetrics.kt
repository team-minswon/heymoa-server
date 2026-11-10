package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.shared.application.afterCommit
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

/**
 * 화자 분리 SLO 의 SLI 계측입니다 (APP-1538). SLI 정의의 정본은 docs repo `projects/PRO-51-…/docs/slo-전체.md` 의
 * 「④ 회의 종료 뒤 화자 분리」입니다. 레지스트리를 [Metrics.globalRegistry] 에서 잡는 이유는
 * [com.heymoa.transcription.application.TranscriptionMetrics] 의 주석에 있습니다.
 *
 * 모두 커밋 뒤에만 셉니다. 롤백된 집음·수신은 다시 일어나고, 그때 한 번 더 세면 한 잡이 둘로 보입니다.
 */
@Component
class DiarizationMetrics {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 사건에서 계열이 태어나면 `increase()` 가 그 사건을 못 셉니다. 태그 조합마다 0 으로 미리 냅니다 (APP-716).
        // 타이머는 표본 없이 계열을 못 내므로 SLO 비율은 카운터로 봅니다
        listOf(SLO_MET, SLO_MISSED).forEach { claimed(it).increment(0.0) }
        DiarizationOutcome.entries.forEach { concluded(it).increment(0.0) }
        ORIGINS.forEach { received(it).increment(0.0) }
    }

    /**
     * **SLI ① 잡 생성 → 집음(p95 ≤ 15초)** 을 잽니다. 처음 집힌 잡만 셉니다 — 반납·lease 만료로 다시 집힌 잡은 줄을 선 시간이
     * 아니라 앞선 조립 시간이 섞입니다. `slo=met` 비율이 95% 이상이면 지킨 것입니다.
     */
    fun claimed(job: DiarizationJob, now: Instant) {
        val wait = job.firstClaimWait(now) ?: return
        afterCommit {
            registry.timer(JOB_CLAIM_WAIT).record(wait)
            claimed(if (wait <= CLAIM_SLO) SLO_MET else SLO_MISSED).increment()
        }
    }

    /**
     * **SLI ② 종료된 회의 중 결과가 난 비율(≥ 99%)** 의 분자(`outcome=succeeded`)와 분모(전체)입니다.
     * [DiarizationOutcome.SUCCEEDED] 에는 소리가 없어 화자 분리를 건너뛴 회의도 들어갑니다.
     * 종결 전이가 모두 지나는 [RecordingPurgeHandler.concluded] 한 곳에서만 부릅니다.
     */
    fun concluded(job: DiarizationJob) {
        val outcome = job.outcome ?: return
        afterCommit { concluded(outcome).increment() }
    }

    /**
     * **SLI ② 의 선행 신호**입니다 — 결과가 webhook 으로 왔나 워치독 재조회(`poll`)로 왔나. `poll` 비율이 오르면 webhook 이 새고 있고,
     * 재조회마저 업체 보존 기간을 넘기면 그 잡은 실패로 끝나 ② 를 깎습니다. 중복 도착은 세지 않습니다.
     * [origin] 은 문자열이라(운영자가 손으로 넣는 값이 있습니다) 모르는 값은 [ORIGIN_OTHER] 로 접습니다.
     */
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
