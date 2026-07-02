package com.realillust.analysis.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.analysis.infra.client.NonRetryableImageAnalysisWorkerClientException
import com.realillust.analysis.infra.client.RetryableImageAnalysisWorkerClientException
import com.realillust.webhook.application.WebhookDeliveryHandler
import com.realillust.webhook.domain.WebhookEventType
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.*

class AnalysisJobHandlerTest {
    private val analysisJobRepository = mockk<AnalysisJobRepository>()
    private val analysisRepository = mockk<AnalysisRepository>()
    private val analysisUsageHandler = mockk<AnalysisUsageHandler>()
    private val webhookDeliveryHandler = mockk<WebhookDeliveryHandler>()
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

    private val service = AnalysisJobHandler(
        analysisJobRepository = analysisJobRepository,
        analysisRepository = analysisRepository,
        analysisUsageHandler = analysisUsageHandler,
        webhookDeliveryHandler = webhookDeliveryHandler,
        workerClient = workerClient,
        properties = properties,
        clock = clock,
    )

    @Test
    fun `처리 가능한 신규 job은 worker 성공 후 사용량을 확정하고 성공 웹훅을 생성한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } returns ImageAnalysisWorkerResponse()
        every { analysisUsageHandler.commit(0L) } returns true
        every {
            webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED)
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
        verify { analysisUsageHandler.commit(0L) }
        verify { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED) }
    }

    @Test
    fun `재시도 가능한 worker 실패는 job을 재예약하고 사용량 예약을 유지한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws RetryableImageAnalysisWorkerClientException("작업자 사용 불가")

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.AVAILABLE)
        assertThat(job.attempts).isEqualTo(1)
        assertThat(job.availableAt).isEqualTo(Instant.parse("2026-06-30T00:20:05Z"))
        assertThat(job.lastErrorCode).isEqualTo("WORKER_RETRYABLE_FAILURE")
        assertThat(analysis.status).isEqualTo(AnalysisStatus.PROCESSING)
        verify(exactly = 0) { analysisUsageHandler.commit(any()) }
        verify(exactly = 0) { analysisUsageHandler.release(any()) }
        verify(exactly = 0) { webhookDeliveryHandler.createForAnalysis(any(), WebhookEventType.ANALYSIS_FAILED) }
    }

    @Test
    fun `재시도를 모두 소진한 worker 실패는 분석 실패 처리 후 사용량을 해제하고 실패 웹훅을 생성한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60), attempts = 2)
        val analysis = analysis()
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws RetryableImageAnalysisWorkerClientException("작업자 사용 불가")
        every { analysisUsageHandler.release(0L) } returns true
        every { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(job.attempts).isEqualTo(3)
        assertThat(job.lastErrorCode).isEqualTo("WORKER_RETRYABLE_FAILURE")
        assertThat(analysis.status).isEqualTo(AnalysisStatus.FAILED)
        verify { analysisUsageHandler.release(0L) }
        verify { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) }
    }

    @Test
    fun `재시도 불가 worker 실패는 분석 실패 처리 후 사용량을 확정하고 실패 웹훅을 생성한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws NonRetryableImageAnalysisWorkerClientException("올바르지 않은 이미지")
        every { analysisUsageHandler.commit(0L) } returns true
        every { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(job.lastErrorCode).isEqualTo("WORKER_NON_RETRYABLE_FAILURE")
        assertThat(analysis.status).isEqualTo(AnalysisStatus.FAILED)
        verify { analysisUsageHandler.commit(0L) }
        verify { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) }
    }

    @Test
    fun `알 수 없는 worker 실패는 재시도 가능한 시스템 실패로 처리한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        val analysis = analysis()
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { workerClient.analyze(any()) } throws IllegalStateException("예상하지 못한 오류")

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.AVAILABLE)
        assertThat(job.availableAt).isEqualTo(Instant.parse("2026-06-30T00:20:05Z"))
        assertThat(job.lastErrorCode).isEqualTo("WORKER_UNKNOWN_FAILURE")
        verify(exactly = 0) { analysisUsageHandler.commit(any()) }
        verify(exactly = 0) { analysisUsageHandler.release(any()) }
    }

    @Test
    fun `오래된 job은 분석 사용량을 만료 처리하고 만료 웹훅 delivery를 생성한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(601))
        val analysis = analysis()
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
        every { analysisRepository.findById(0L) } returns analysis
        every { analysisUsageHandler.expire(0L) } returns true
        every { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED) } returns 1

        val processedCount = service.processDueJobs(1)

        assertThat(processedCount).isEqualTo(1)
        assertThat(job.status).isEqualTo(AnalysisJobStatus.EXPIRED)
        assertThat(analysis.status).isEqualTo(AnalysisStatus.EXPIRED)
        verify { analysisUsageHandler.expire(0L) }
        verify { webhookDeliveryHandler.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED) }
        verify(exactly = 0) { workerClient.analyze(any()) }
    }

    @Test
    fun `분석이 없으면 job을 만료 처리한다`() {
        val job = job(availableAt = Instant.now(clock).minusSeconds(60))
        every { analysisJobRepository.findDueWithLock(1, Instant.now(clock)) } returns listOf(job)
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
