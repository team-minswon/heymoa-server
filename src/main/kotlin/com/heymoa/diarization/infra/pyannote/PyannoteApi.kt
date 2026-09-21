package com.heymoa.diarization.infra.pyannote

import com.heymoa.diarization.infra.pyannote.dto.DiarizationApiResult
import com.heymoa.diarization.infra.pyannote.dto.DiarizeApiRequest
import com.heymoa.diarization.infra.pyannote.dto.DiarizeApiResponse
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.GetExchange
import org.springframework.web.service.annotation.PostExchange

/**
 * pyannote 화자 분리 (APP-419).
 *
 * 조회가 있는 이유는 **webhook 이 샐 수 있어서**다. 결과 보존이 24시간이라 그 안에
 * 워치독이 이것으로 주워 온다.
 *
 * 계약: https://docs.pyannote.ai/api-reference/diarize
 */
interface PyannoteApi {
    @CircuitBreaker(name = "pyannote")
    @PostExchange("/diarize")
    fun diarize(@RequestBody request: DiarizeApiRequest): DiarizeApiResponse

    @CircuitBreaker(name = "pyannote")
    @GetExchange("/jobs/{jobId}")
    fun job(@PathVariable jobId: String): DiarizationApiResult
}
