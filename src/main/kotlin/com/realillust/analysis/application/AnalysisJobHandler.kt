package com.realillust.analysis.application

import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import com.realillust.analysis.infra.client.NonRetryableImageAnalysisWorkerClientException
import com.realillust.analysis.infra.client.RetryableImageAnalysisWorkerClientException
import com.realillust.webhook.application.WebhookDeliveryHandler
import com.realillust.webhook.domain.WebhookEventType
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Component
class AnalysisJobHandler(
    private val analysisJobRepository: AnalysisJobRepository,
    private val analysisRepository: AnalysisRepository,
    private val analysisUsageHandler: AnalysisUsageHandler,
    private val webhookDeliveryHandler: WebhookDeliveryHandler,
    private val workerClient: ImageAnalysisWorkerClient,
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
        return analysisJobRepository.findDueWithLock(limit, now).onEach { processJob(it, now) }.size
    }

    private fun processJob(job: AnalysisJob, now: Instant) {
        val analysis = analysisRepository.findById(job.analysisId)
        if (analysis == null) {
            job.markExpired("ANALYSIS_NOT_FOUND")
            analysisJobRepository.save(job)
            return
        }

        if (isStale(job, now)) {
            expireJob(job, analysis)
            return
        }

        analysis.markQueued()
        analysis.markProcessing()
        job.markProcessing(now, WORKER_ID)
        analysisRepository.save(analysis)
        analysisJobRepository.save(job)

        val request = ImageAnalysisWorkerRequest(
            analysisId = analysis.publicId.toString(),
            organizationId = analysis.organizationId,
            requestPayload = analysis.requestPayload,
        )

        try {
            workerClient.analyze(request)
            completeSuccess(job, analysis)
        } catch (exception: NonRetryableImageAnalysisWorkerClientException) {
            completeNonRetryableFailure(job, analysis)
        } catch (exception: RetryableImageAnalysisWorkerClientException) {
            handleRetryableFailure(job, analysis, "WORKER_RETRYABLE_FAILURE")
        } catch (exception: RuntimeException) {
            handleRetryableFailure(job, analysis, "WORKER_UNKNOWN_FAILURE")
        }
    }

    private fun isStale(job: AnalysisJob, now: Instant): Boolean {
        val staleCutoff = now.minus(properties.staleTimeout)
        return !job.availableAt.isAfter(staleCutoff)
    }

    private fun completeSuccess(job: AnalysisJob, analysis: Analysis) {
        analysis.markSucceeded()
        job.markSucceeded()
        analysisRepository.save(analysis)
        analysisJobRepository.save(job)
        analysisUsageHandler.commit(analysis.id)
        webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED)
    }

    private fun completeNonRetryableFailure(job: AnalysisJob, analysis: Analysis) {
        analysis.markFailed()
        job.markFailed("WORKER_NON_RETRYABLE_FAILURE")
        analysisRepository.save(analysis)
        analysisJobRepository.save(job)
        analysisUsageHandler.commit(analysis.id)
        webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED)
    }

    private fun handleRetryableFailure(job: AnalysisJob, analysis: Analysis, errorCode: String) {
        if (job.attempts >= properties.maxAttempts) {
            analysis.markFailed()
            job.markFailed(errorCode)
            analysisRepository.save(analysis)
            analysisJobRepository.save(job)
            analysisUsageHandler.release(analysis.id)
            webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED)
            return
        }

        val nextAvailableAt = Instant.now(clock).plus(properties.backoffForAttempt(job.attempts))
        job.markAvailableForRetry(nextAvailableAt, errorCode)
        analysisJobRepository.save(job)
    }

    private fun expireJob(job: AnalysisJob, analysis: Analysis) {
        analysis.markExpired()
        job.markExpired()
        analysisRepository.save(analysis)
        analysisJobRepository.save(job)
        analysisUsageHandler.expire(analysis.id)
        webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED)
    }

    companion object {
        private const val WORKER_ID = "analysis-job-scheduler"
    }
}
