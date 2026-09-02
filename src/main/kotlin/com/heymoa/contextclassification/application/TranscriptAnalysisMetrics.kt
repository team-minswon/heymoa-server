package com.heymoa.contextclassification.application

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * 노트 락 대기와 apply 본문을 따로 잰다. 회의 종료가 같은 행을 잡아 꼬리가 거기서 난다.
 *
 * 발행 대기 게이지 둘은 스크레이프 때 DB 를 읽는다. 스위퍼 tick 에 묻히지 않는 이유는 스위퍼를
 * 꺼 둔 동안에도 쌓이는 것이 보여야 하기 때문이다. 브로커가 오래 죽어 있으면 여기서 드러난다.
 */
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
