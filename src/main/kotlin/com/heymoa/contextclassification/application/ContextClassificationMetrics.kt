package com.heymoa.contextclassification.application

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * apply 의 꼬리는 빈도가 아니라 회의 종료와 겹치는 한 순간에서 난다 — `EndMeetingService` 가 같은
 * Note 행을 잡기 때문이다. 그래서 평균이 아니라 **최댓값**을 봐야 하고, 락 획득을 apply 본문과
 * 분리해 재야 원인이 락인지 질의인지 갈린다. Timer 가 max 를 함께 낸다.
 */
@Component
class ContextClassificationMetrics {
    fun legacyContextRangeOmitted() = Metrics.globalRegistry.counter(LEGACY_CONTEXT_RANGE_OMITTED).increment()

    fun noteLockAcquired(nanos: Long) = Metrics.globalRegistry.timer(NOTE_LOCK_WAIT).record(nanos, TimeUnit.NANOSECONDS)

    fun applied(nanos: Long) = Metrics.globalRegistry.timer(APPLY_TOTAL).record(nanos, TimeUnit.NANOSECONDS)

    companion object {
        const val LEGACY_CONTEXT_RANGE_OMITTED =
            "contextclassification.apply.context_from_sequence.omitted"
        const val NOTE_LOCK_WAIT = "contextclassification.apply.note_lock.wait"
        const val APPLY_TOTAL = "contextclassification.apply.total"
    }
}
