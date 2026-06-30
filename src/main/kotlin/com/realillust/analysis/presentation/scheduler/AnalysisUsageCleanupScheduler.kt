package com.realillust.analysis.presentation.scheduler

import com.realillust.analysis.application.AnalysisUsageCleanupProperties
import com.realillust.analysis.application.AnalysisUsageService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AnalysisUsageCleanupScheduler(
    private val analysisUsageService: AnalysisUsageService,
    private val properties: AnalysisUsageCleanupProperties,
) {
    @Scheduled(fixedDelayString = "\${analysis.usage-cleanup.fixed-delay}")
    fun run() {
        analysisUsageService.expireStaleReservations(properties.batchSize)
    }
}
