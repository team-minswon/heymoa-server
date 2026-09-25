package com.heymoa.diarization.infra.pyannote.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.heymoa.diarization.infra.DiarizationProperties

/**
 * 제출 요청 (APP-419).
 *
 * `transcription` 을 안 쓴다 — **우리가 이미 전사한다.** 켜면 같은 일을 두 번 하고 과금도 는다.
 */
data class DiarizeApiRequest(
    /** 합본의 presigned URL. 업체가 여기서 받아 간다 */
    val url: String,
    /** 결과를 받을 우리 주소. **인프라에 등록하는 값이 아니라 요청 본문의 필드다** */
    val webhook: String,
    @field:JsonUnwrapped
    @get:JsonUnwrapped
    val options: DiarizationProperties.DiarizeOptions,
)

/** 제출 응답. **`jobId` 를 받는 즉시 저장한다** — 결과 보존이 24시간이라 없으면 복구 불가다. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class DiarizeApiResponse(val jobId: String, val status: String)

/**
 * 조회·webhook 본문 (APP-419).
 *
 * `output` 이 없을 수 있다 — `webhookStatusOnly` 면 `jobId`·`status` 만 오고, 그때는
 * **결과를 다시 조회한다.**
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class DiarizationApiResult(val jobId: String, val status: String, val output: Output? = null) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Output(val diarization: List<Turn> = emptyList())

    /** 초 단위 실수로 온다. 회의 축 변환은 [com.heymoa.diarization.domain] 이 한다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Turn(val speaker: String, val start: Double, val end: Double)

    /** 업체가 더 보낼 것이 없는 상태인가. webhook 은 이 셋에만 온다. */
    fun isTerminal(): Boolean = status in TERMINAL

    fun succeeded(): Boolean = status == SUCCEEDED

    companion object {
        const val SUCCEEDED = "succeeded"
        private val TERMINAL = setOf(SUCCEEDED, "failed", "canceled")
    }
}
