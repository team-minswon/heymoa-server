package com.heymoa.diarization.infra.pyannote

import com.heymoa.diarization.application.DiarizationProviderPort
import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.application.dto.DiarizeApiResponse
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.GetExchange
import org.springframework.web.service.annotation.PostExchange

/** 계약: https://docs.pyannote.ai/api-reference/diarize */
interface PyannoteApi : DiarizationProviderPort {
    @CircuitBreaker(name = "pyannote")
    @PostExchange("/diarize")
    override fun diarize(@RequestBody request: DiarizeApiRequest): DiarizeApiResponse

    @CircuitBreaker(name = "pyannote")
    @GetExchange("/jobs/{jobId}")
    override fun fetchJobRaw(@PathVariable jobId: String): String
}
