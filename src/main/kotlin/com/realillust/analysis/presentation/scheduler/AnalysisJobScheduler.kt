package com.realillust.analysis.presentation.scheduler

import com.realillust.analysis.application.AnalysisJobProperties
import com.realillust.analysis.application.AnalysisJobService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AnalysisJobScheduler(
    private val analysisJobService: AnalysisJobService,
    private val properties: AnalysisJobProperties,
) {
    @Scheduled(fixedDelayString = "\${analysis.job.fixed-delay}")
    fun run() {
        analysisJobService.processDueJobs(properties.batchSize)
    }
}
