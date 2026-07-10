package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ImageAnalysisWorkerRequest
import com.heymoa.analysis.application.dto.ImageAnalysisWorkerResponse

interface ImageAnalysisWorkerClient {

    fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse
}
