package com.heymoa.diarization.infra.pyannote

import com.heymoa.diarization.application.DiarizationProviderPort
import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.application.dto.DiarizeApiResponse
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
interface PyannoteApi : DiarizationProviderPort {
    @CircuitBreaker(name = "pyannote")
    @PostExchange("/diarize")
    override fun diarize(@RequestBody request: DiarizeApiRequest): DiarizeApiResponse

    /** 원문을 그대로 받는다. 파싱하면 모르는 필드가 사라져 원문 보존([com.heymoa.diarization.domain.DiarizationJob.rawResult])이 안 된다. */
    @CircuitBreaker(name = "pyannote")
    @GetExchange("/jobs/{jobId}")
    override fun fetchJobRaw(@PathVariable jobId: String): String
}
