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
    @field:NotBlank val scope: String,
    @field:NotBlank val criteria: String,
    @param:JsonProperty(required = true) val unavailableReason: String?,
) {
    @JsonIgnore
    @AssertTrue
    fun isUnavailableReasonPresentOrAbsent() = unavailableReason?.isBlank() != true

    /** 관찰이 없으면 평가 불가 이유가 있어야 하고, 관찰이 있으면 이유가 없어야 한다. */
    @JsonIgnore
    @AssertTrue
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
        @field:NotBlank val observation: String,
        @field:NotBlank val suggestion: String,
        @field:Valid val proposals: List<MeetingAnalysisReferenceRequest>,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue
        fun isEvidenced() = proposals.isNotEmpty() || citations.isNotEmpty()

        @JsonIgnore
        @AssertTrue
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
