package com.realillust.inspection.infra.client

import com.realillust.inspection.application.ImageAnalysisWorkerClient
import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import kotlin.time.DurationUnit
import kotlin.time.toDuration

@Component
class ImageAnalysisWorkerRestClient(private val httpClient: ImageAnalysisWorkerHttpClient) :
    ImageAnalysisWorkerClient {

    override fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse {
        val startedAt = System.nanoTime()
        val response = httpClient.analyze(
            image = request.image,
            temporaryField = request.temporaryField,
        )
        val durationMs = (System.nanoTime() - startedAt).toDuration(DurationUnit.NANOSECONDS).inWholeMilliseconds
        log.info("image_analysis_worker_completed durationMs={}", durationMs)
        return response
    }

    companion object {
        private val log = LoggerFactory.getLogger(ImageAnalysisWorkerRestClient::class.java)
    }
}
