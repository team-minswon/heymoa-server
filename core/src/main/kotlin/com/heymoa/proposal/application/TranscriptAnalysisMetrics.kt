package com.heymoa.proposal.application

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.concurrent.TimeUnit

@Component
class TranscriptAnalysisMetrics(private val runQueryDao: TranscriptAnalysisRunQueryDao, private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    init {
        Gauge.builder(PUBLISH_PENDING) { runQueryDao.findPublishBacklog().pending.toDouble() }
            .description("노트 토픽 발행 대기 run 수")
            .register(registry)
        Gauge.builder(PUBLISH_OLDEST_AGE) {
            runQueryDao.findPublishBacklog().oldestCompletedAt
                ?.let { Duration.between(it, clock.instant()).seconds.toDouble() }
                ?: 0.0
        }
            .description("가장 오래 기다린 발행 대기 run 의 나이(초)")
            .register(registry)
    }

    fun noteLockAcquired(nanos: Long) = registry.timer(NOTE_LOCK_WAIT).record(nanos, TimeUnit.NANOSECONDS)

    fun applied(nanos: Long) = registry.timer(APPLY_TOTAL).record(nanos, TimeUnit.NANOSECONDS)

    companion object {
        const val NOTE_LOCK_WAIT = "contextclassification.apply.note_lock.wait"
        const val APPLY_TOTAL = "contextclassification.apply.total"
        const val PUBLISH_PENDING = "contextclassification.publish.pending"
        const val PUBLISH_OLDEST_AGE = "contextclassification.publish.oldest_age_seconds"
    }
}
