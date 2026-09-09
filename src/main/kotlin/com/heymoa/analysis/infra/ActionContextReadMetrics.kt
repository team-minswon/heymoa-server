package com.heymoa.analysis.infra

import io.micrometer.core.instrument.Metrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

@Component
class ActionContextReadMetrics {
    private val log = LoggerFactory.getLogger(javaClass)

    fun record(errorType: String?, elapsedNanos: Long, segments: Int?, truncated: Boolean?) {
        try {
            val outcome = if (errorType == null) "success" else "failure"
            Metrics.globalRegistry.timer(
                "analysis.action_context.read",
                "outcome",
                outcome,
                "error_type",
                errorType ?: "none",
            )
                .record(elapsedNanos, TimeUnit.NANOSECONDS)
            if (segments != null) {
                Metrics.globalRegistry.summary("analysis.action_context.segments", "truncated", truncated.toString())
                    .record(segments.toDouble())
            }
        } catch (error: RuntimeException) {
            log.debug("액션 문맥 조회 계측 실패: errorType={}", error.javaClass.simpleName)
        }
    }
}
