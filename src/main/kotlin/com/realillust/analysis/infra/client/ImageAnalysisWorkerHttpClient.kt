package com.realillust.analysis.infra.client

import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import org.springframework.core.io.Resource
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

@HttpExchange
interface ImageAnalysisWorkerHttpClient {

    @PostExchange(
        url = "/analyses",
        contentType = MediaType.MULTIPART_FORM_DATA_VALUE,
        accept = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun analyze(
        @RequestPart("image") image: Resource,
        @RequestPart("temporaryField") temporaryField: String,
    ): ImageAnalysisWorkerResponse
}
