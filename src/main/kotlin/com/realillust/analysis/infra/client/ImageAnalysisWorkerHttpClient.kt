package com.realillust.analysis.infra.client

import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

@HttpExchange
interface ImageAnalysisWorkerHttpClient {

    @PostExchange(
        url = "/analyses",
        contentType = MediaType.APPLICATION_JSON_VALUE,
        accept = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun analyze(@RequestBody request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse
}
