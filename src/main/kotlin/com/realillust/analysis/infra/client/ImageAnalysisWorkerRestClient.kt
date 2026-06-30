package com.realillust.analysis.infra.client

import com.realillust.analysis.application.ImageAnalysisWorkerClient
import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import kotlin.time.DurationUnit
import kotlin.time.toDuration

@Component
class ImageAnalysisWorkerRestClient(private val httpClient: ImageAnalysisWorkerHttpClient) :
    ImageAnalysisWorkerClient {

    override fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse {
        val startedAt = System.nanoTime()
        val response = httpClient.analyze(request)
        val durationMs = (System.nanoTime() - startedAt).toDuration(DurationUnit.NANOSECONDS).inWholeMilliseconds
        log.info("image_analysis_worker_completed analysisId={} durationMs={}", request.analysisId, durationMs)
        return response
    }

    companion object {
        private val log = LoggerFactory.getLogger(ImageAnalysisWorkerRestClient::class.java)
    }
}
