package com.realillust.analysis.application

import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.analysis.infra.client.NonRetryableImageAnalysisWorkerClientException
import com.realillust.analysis.infra.client.RetryableImageAnalysisWorkerClientException
import com.realillust.webhook.application.WebhookDeliveryService
import com.realillust.webhook.domain.WebhookEventType
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class AnalysisJobServiceTest {
    private val analysisJobRepository = mockk<AnalysisJobRepository>()
    private val analysisRepository = mockk<AnalysisRepository>()
    private val analysisUsageService = mockk<AnalysisUsageService>()
    private val webhookDeliveryService = mockk<WebhookDeliveryService>()
    private val workerClient = mockk<ImageAnalysisWorkerClient>()
    private val properties = AnalysisJobProperties(
        fixedDelay = Duration.ofSeconds(10),
        staleTimeout = Duration.ofMinutes(10),
        batchSize = 20,
        maxAttempts = 3,
        retryBackoffs = listOf(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(45)),
    )
    private val clock = Clock.fixed(Instant.parse("2026-06-30T00:20:00Z"), ZoneOffset.UTC)

    init {
        every { analysisJobRepository.save(any()) } answers { firstArg() }
        every { analysisRepository.save(any()) } answers { firstArg() }
    }

    private val service = AnalysisJobService(
        analysisJobRepository = analysisJobRepository,
        analysisRepository = analysisRepository,
        analysisUsageService = analysisUsageService,
        webhookDeliveryService = webhookDeliveryService,
        workerClient = workerClient,
        properties = properties,
        clock = clock,
    )

    @Test
    fun `fresh due job dispatches worker succeeds commits usage and creates succeeded webhook`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } returns ImageAnalysisWorkerResponse()
        every { analysisUsageService.commit(0L) } returns true
        every {
            webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED)
        } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(job.attempts).isEqualTo(1)
        assertThat(analysis.status).isEqualTo(AnalysisStatus.SUCCEEDED)
        verify {
            workerClient.analyze(
                match {
                    it.analysisId == analysis.publicId.toString() &&
                        it.organizationId == 10L &&
                        it.requestPayload == analysis.requestPayload
                },
            )
        }
        verify { analysisUsageService.commit(0L) }
        verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED) }
    }

    @Test
    fun `retryable worker failure reschedules job and keeps usage reserved`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws RetryableImageAnalysisWorkerClientException("worker unavailable")

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.AVAILABLE)
        assertThat(job.attempts).isEqualTo(1)
        assertThat(job.availableAt).isEqualTo(Instant.parse("2026-06-30T00:20:05Z"))
        assertThat(job.lastErrorCode).isEqualTo("WORKER_RETRYABLE_FAILURE")
        assertThat(analysis.status).isEqualTo(AnalysisStatus.PROCESSING)
        verify(exactly = 0) { analysisUsageService.commit(any()) }
        verify(exactly = 0) { analysisUsageService.release(any()) }
        verify(exactly = 0) { webhookDeliveryService.createForAnalysis(any(), WebhookEventType.ANALYSIS_FAILED) }
    }

    @Test
    fun `exhausted retryable worker failure fails analysis releases usage and creates failed webhook`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60), attempts = 2)
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws RetryableImageAnalysisWorkerClientException("worker unavailable")
        every { analysisUsageService.release(0L) } returns true
        every { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(job.attempts).isEqualTo(3)
        assertThat(job.lastErrorCode).isEqualTo("WORKER_RETRYABLE_FAILURE")
        assertThat(analysis.status).isEqualTo(AnalysisStatus.FAILED)
        verify { analysisUsageService.release(0L) }
        verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) }
    }

    @Test
    fun `non retryable worker failure fails analysis commits usage and creates failed webhook`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws NonRetryableImageAnalysisWorkerClientException("invalid image")
        every { analysisUsageService.commit(0L) } returns true
        every { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(job.lastErrorCode).isEqualTo("WORKER_NON_RETRYABLE_FAILURE")
        assertThat(analysis.status).isEqualTo(AnalysisStatus.FAILED)
        verify { analysisUsageService.commit(0L) }
        verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) }
    }

    @Test
    fun `unknown worker failure is treated as retryable system failure`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws IllegalStateException("unexpected")

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.AVAILABLE)
        assertThat(job.availableAt).isEqualTo(Instant.parse("2026-06-30T00:20:05Z"))
        assertThat(job.lastErrorCode).isEqualTo("WORKER_UNKNOWN_FAILURE")
        verify(exactly = 0) { analysisUsageService.commit(any()) }
        verify(exactly = 0) { analysisUsageService.release(any()) }
    }

    @Test
    fun `stale due job expires analysis usage and creates expired webhook delivery`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(601))
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { analysisUsageService.expire(0L) } returns true
        every { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED) } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.EXPIRED)
        assertThat(analysis.status).isEqualTo(AnalysisStatus.EXPIRED)
        verify { analysisUsageService.expire(0L) }
        verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED) }
        verify(exactly = 0) { workerClient.analyze(any()) }
    }

    @Test
    fun `missing analysis expires job`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns null

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.EXPIRED)
        assertThat(job.lastErrorCode).isEqualTo("ANALYSIS_NOT_FOUND")
        verify(exactly = 0) { workerClient.analyze(any()) }
    }

    private fun job(availableAt: Instant, attempts: Int = 0): AnalysisJob = AnalysisJob(
        analysisId = 0L,
        status = AnalysisJobStatus.AVAILABLE,
        attempts = attempts,
        availableAt = availableAt,
    )

    private fun analysis(): Analysis = Analysis(
        publicId = UUID.randomUUID(),
        organizationId = 10L,
        apiKeyId = 20L,
        source = AnalysisSource.API,
        status = AnalysisStatus.RECEIVED,
        requestPayload = ObjectMapper().readTree("""{"input":{"kind":"test"}}"""),
    )
}
