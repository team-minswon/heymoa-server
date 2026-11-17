package com.heymoa.diarization.application.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.heymoa.shared.infra.DiarizationProperties

data class DiarizeApiRequest(
    val url: String,
    /** 결과를 받을 주소입니다. 업체 계약상 인프라 설정이 아니라 요청 본문의 필드입니다. */
    val webhook: String,
    @field:JsonUnwrapped
    @get:JsonUnwrapped
    val options: DiarizationProperties.DiarizeOptions,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class DiarizeApiResponse(val jobId: String, val status: String)

/** `webhookStatusOnly` 면 `output` 없이 `jobId`·`status` 만 옵니다. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class DiarizationApiResult(val jobId: String, val status: String, val output: Output? = null) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Output(val diarization: List<Turn> = emptyList())

    /** 업체는 초 단위 실수로 줍니다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Turn(val speaker: String, val start: Double, val end: Double)

    fun isTerminal(): Boolean = status in TERMINAL

    fun succeeded(): Boolean = status == SUCCEEDED

    companion object {
        const val SUCCEEDED = "succeeded"
        private val TERMINAL = setOf(SUCCEEDED, "failed", "canceled")
    }
}
