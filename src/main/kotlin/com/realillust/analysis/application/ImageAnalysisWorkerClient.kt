package com.realillust.analysis.application

import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse

interface ImageAnalysisWorkerClient {

    fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse
}
