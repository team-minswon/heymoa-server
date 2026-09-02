package com.heymoa.contextclassification.application

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/** 노트 락 대기와 apply 본문을 따로 잰다. 회의 종료가 같은 행을 잡아 꼬리가 거기서 난다. */
@Component
class TranscriptAnalysisMetrics {
    fun noteLockAcquired(nanos: Long) = Metrics.globalRegistry.timer(NOTE_LOCK_WAIT).record(nanos, TimeUnit.NANOSECONDS)

    fun applied(nanos: Long) = Metrics.globalRegistry.timer(APPLY_TOTAL).record(nanos, TimeUnit.NANOSECONDS)

    companion object {
        const val NOTE_LOCK_WAIT = "contextclassification.apply.note_lock.wait"
        const val APPLY_TOTAL = "contextclassification.apply.total"
    }
}
