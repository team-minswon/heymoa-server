package com.realillust.analysis.application

import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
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
    private val properties = AnalysisJobProperties(
        fixedDelay = Duration.ofSeconds(10),
        staleTimeout = Duration.ofMinutes(10),
        batchSize = 20,
    )
    private val clock = Clock.fixed(Instant.parse("2026-06-30T00:20:00Z"), ZoneOffset.UTC)
    private val service = AnalysisJobService(
        analysisJobRepository = analysisJobRepository,
        analysisRepository = analysisRepository,
        analysisUsageService = analysisUsageService,
        webhookDeliveryService = webhookDeliveryService,
        properties = properties,
        clock = clock,
    )

    @Test
    fun `fresh due job is marked processing without real worker dispatch`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.PROCESSING)
        assertThat(job.attempts).isEqualTo(1)
        assertThat(analysis.status).isEqualTo(AnalysisStatus.PROCESSING)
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
    }

    private fun job(availableAt: Instant): AnalysisJob = AnalysisJob(
        analysisId = 0L,
        status = AnalysisJobStatus.AVAILABLE,
        attempts = 0,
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
