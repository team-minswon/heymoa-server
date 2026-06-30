package com.realillust.analysis.application

import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import com.realillust.webhook.application.WebhookDeliveryService
import com.realillust.webhook.domain.WebhookEventType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Service
class AnalysisJobService(
    private val analysisJobRepository: AnalysisJobRepository,
    private val analysisRepository: AnalysisRepository,
    private val analysisUsageService: AnalysisUsageService,
    private val webhookDeliveryService: WebhookDeliveryService,
    private val properties: AnalysisJobProperties,
    private val clock: Clock,
) {
    @Transactional
    fun create(analysisId: Long): AnalysisJob = analysisJobRepository.save(
        AnalysisJob(
            analysisId = analysisId,
            status = AnalysisJobStatus.AVAILABLE,
            attempts = 0,
            availableAt = Instant.now(clock),
        ),
    )

    @Transactional
    fun processDueJobs(limit: Int): Int {
        val now = Instant.now(clock)
        val staleCutoff = now.minus(properties.staleTimeout)
        return analysisJobRepository.findDue(limit, now).onEach {
            val analysis = analysisRepository.findById(it.analysisId)
            if (analysis == null) {
                it.markExpired("ANALYSIS_NOT_FOUND")
            } else if (!it.availableAt.isAfter(staleCutoff)) {
                analysis.markExpired()
                it.markExpired()
                analysisUsageService.expire(analysis.id)
                webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED)
            } else {
                analysis.markQueued()
                analysis.markProcessing()
                it.markProcessing(now, WORKER_ID)
            }
        }.size
    }

    companion object {
        private const val WORKER_ID = "analysis-job-scheduler"
    }
}
