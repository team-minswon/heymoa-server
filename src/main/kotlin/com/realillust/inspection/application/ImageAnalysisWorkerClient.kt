package com.realillust.inspection.application

import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse

interface ImageAnalysisWorkerClient {

    fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse
}
