package com.heymoa.shared.infra

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

@Component
class AnalysisRequestMetrics {
    private val registry = Metrics.globalRegistry

    init {
        expiredCounter(KIND_MEETING).increment(0.0)
        lateCallbackCounter(KIND_MEETING).increment(0.0)
        requesterLeftCounter().increment(0.0)
    }

    fun requesterLeft() = requesterLeftCounter().increment()

    private fun requesterLeftCounter() = registry.counter(REQUESTER_LEFT)

    fun expired(kind: String, count: Int) = expiredCounter(kind).increment(count.toDouble())

    fun lateCallback(kind: String) = lateCallbackCounter(kind).increment()

    private fun expiredCounter(kind: String) = registry.counter(REQUEST_EXPIRED, "kind", kind)

    private fun lateCallbackCounter(kind: String) = registry.counter(CALLBACK_LATE, "kind", kind)

    companion object {
        const val REQUEST_EXPIRED = "analysis.request.expired"
        const val CALLBACK_LATE = "analysis.callback.late"
        const val REQUESTER_LEFT = "analysis.request.requester_left"
        const val KIND_MEETING = "meeting"
    }
}
