package com.heymoa.analysis.infra

import com.heymoa.analysis.application.AnalysisWatchdog
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(prefix = "analysis.watchdog", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class AnalysisWatchdogScheduler(private val analysisWatchdog: AnalysisWatchdog) {
    @Scheduled(fixedDelayString = "\${analysis.watchdog.interval:PT1M}")
    fun run() {
        analysisWatchdog.sweep()
    }
}
