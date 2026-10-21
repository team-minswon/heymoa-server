package com.heymoa.shared.infra

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/**
 * 분석 요청의 12분 한도 계측. 레지스트리를 [Metrics.globalRegistry]에서 잡는 이유는
 * [com.heymoa.transcription.application.TranscriptionMetrics]의 주석에 있다.
 *
 * 첫 사건에서 계열이 태어나면 `increase()` 가 그 사건을 못 세므로 기동 때 0 으로 등록한다 (APP-755 와 같은 판단).
 * `kind` 는 회의·프로젝트 둘뿐이다.
 */
@Component
class AnalysisRequestMetrics {
    private val registry = Metrics.globalRegistry

    init {
        KINDS.forEach {
            expiredCounter(it).increment(0.0)
            lateCallbackCounter(it).increment(0.0)
        }
        requesterLeftCounter().increment(0.0)
    }

    /** 자동 분석 요청자를 풀었는데 접수를 잡기 전에 그 사람이 워크스페이스를 떠나 거절된 접수 하나(APP-1306). */
    fun requesterLeft() = requesterLeftCounter().increment()

    private fun requesterLeftCounter() = registry.counter(REQUESTER_LEFT)

    /** 스윕이 이번 주기에 `expired_at` 을 새로 적은 행 수. */
    fun expired(kind: String, count: Int) = expiredCounter(kind).increment(count.toDouble())

    /** 한도를 넘긴 뒤 수락한 콜백 하나. */
    fun lateCallback(kind: String) = lateCallbackCounter(kind).increment()

    private fun expiredCounter(kind: String) = registry.counter(REQUEST_EXPIRED, "kind", kind)

    private fun lateCallbackCounter(kind: String) = registry.counter(CALLBACK_LATE, "kind", kind)

    companion object {
        const val REQUEST_EXPIRED = "analysis.request.expired"
        const val CALLBACK_LATE = "analysis.callback.late"
        const val REQUESTER_LEFT = "analysis.request.requester_left"
        const val KIND_MEETING = "meeting"
        const val KIND_PROJECT = "project"
        private val KINDS = listOf(KIND_MEETING, KIND_PROJECT)
    }
}
