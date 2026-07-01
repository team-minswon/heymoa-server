package com.realillust.analysis.presentation.scheduler

import com.realillust.analysis.application.AnalysisJobHandler
import com.realillust.analysis.application.AnalysisJobProperties
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AnalysisJobScheduler(
    private val analysisJobHandler: AnalysisJobHandler,
    private val properties: AnalysisJobProperties,
) {
    @Scheduled(fixedDelayString = "\${analysis.job.fixed-delay}")
    fun run() {
        analysisJobHandler.processDueJobs(properties.batchSize)
    }
}
