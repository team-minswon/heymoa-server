package com.realillust.inspection.infra.client

import com.realillust.inspection.application.ImageAnalysisWorkerClient
import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import org.springframework.stereotype.Component

@Component
class ImageAnalysisWorkerRestClient(
    private val httpClient: ImageAnalysisWorkerHttpClient,
) : ImageAnalysisWorkerClient {

    override fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse {
        return httpClient.analyze(
            image = request.image,
            temporaryField = request.temporaryField,
        )
    }
}
