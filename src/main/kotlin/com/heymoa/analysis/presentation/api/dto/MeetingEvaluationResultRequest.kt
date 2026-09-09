package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingEvaluationResult
import com.heymoa.analysis.domain.MeetingEvaluationAxis
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank

data class MeetingEvaluationResultRequest(
    @field:Valid val observations: List<Observation>,
    @field:NotBlank(message = "SCOPE_BLANK") val scope: String,
    @field:NotBlank(message = "CRITERIA_BLANK") val criteria: String,
    @param:JsonProperty(required = true) val unavailableReason: String?,
) {
    @JsonIgnore
    @AssertTrue(message = "UNAVAILABLE_REASON_BLANK")
    fun isUnavailableReasonPresentOrAbsent() = unavailableReason?.isBlank() != true

    /** 관찰이 없으면 평가 불가 이유가 있어야 하고, 관찰이 있으면 이유가 없어야 한다. */
    @JsonIgnore
    @AssertTrue(message = "OBSERVATIONS_UNAVAILABLE_MISMATCH")
    fun isObservationsConsistent() = observations.isEmpty() == (unavailableReason != null)

    fun toResult() = MeetingEvaluationResult(
        observations.map {
            it.toObservation()
        },
        scope,
        criteria,
        unavailableReason,
    )

    data class Observation(
        val axis: MeetingEvaluationAxis,
        @field:NotBlank(message = "OBSERVATION_BLANK") val observation: String,
        @field:NotBlank(message = "SUGGESTION_BLANK") val suggestion: String,
        @field:Valid val proposals: List<MeetingAnalysisReferenceRequest>,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "OBSERVATION_WITHOUT_EVIDENCE")
        fun isEvidenced() = proposals.isNotEmpty() || citations.isNotEmpty()

        /**
         * `List<@Tsid String>` 은 코틀린이 타입 인자 애노테이션을 바이트코드에 안 남겨 validator 가 안 문다
         * (`AgentChatRequests` 참고). null 원소도 여기서 잡는다 — Jackson 코틀린 모듈은 `[null]` 을 통과시킨다.
         */
        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        @Suppress("SENSELESS_COMPARISON")
        fun isCitationsTsid() = citations.all { it != null && TSID.isValid(it) }

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        fun toObservation() = MeetingEvaluationResult.Observation(
            axis,
            observation,
            suggestion,
            proposals.map {
                it.toReference()
            },
            citations,
        )
    }
}
