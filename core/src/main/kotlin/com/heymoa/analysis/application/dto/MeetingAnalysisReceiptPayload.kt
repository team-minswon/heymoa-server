package com.heymoa.analysis.application.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.dto.MeetingRegionReceipt
import com.heymoa.analysis.domain.MeetingAnalysisSchema
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import tools.jackson.databind.JsonNode

data class MeetingAnalysisReceiptPayload(
    val schemaVersion: Int? = null,
    val requestId: String? = null,
    val runId: String,
    val noteId: String? = null,
    val projectId: String? = null,
    @field:NotBlank val inputVersion: String,
    val status: MeetingAnalysisStatus,
    val requestedRegions: List<MeetingAnalysisRegion>? = null,
    val regions: List<@Valid Region>,
) {
    @JsonIgnore
    @AssertTrue
    fun isEnvelopeOfItsSchema() = when (schemaVersion) {
        null -> requestId != null && noteId != null && projectId != null && !requestedRegions.isNullOrEmpty()
        MeetingAnalysisSchema.V2 -> requestId == null && noteId == null && projectId == null && requestedRegions == null
        else -> false
    }

    @JsonIgnore
    @AssertTrue
    fun isRequestedRegionsDistinct() = requestedRegions?.let { it.distinct().size == it.size } ?: true

    @JsonIgnore
    @AssertTrue
    fun isRegionsDistinct() = regions.map { it.region }.distinct().size == regions.size

    @JsonIgnore
    @AssertTrue
    fun isRegionsMatchingRequested() = requestedRegions == null || regions.map { it.region } == requestedRegions

    @JsonIgnore
    @AssertTrue
    fun isRunningSettled() = status != MeetingAnalysisStatus.RUNNING ||
        (regions.isNotEmpty() && regions.none { it.status == MeetingRegionStatus.PENDING })

    @JsonIgnore
    @AssertTrue
    fun isTerminalSettled() =
        status != MeetingAnalysisStatus.TERMINAL || regions.none { it.status == MeetingRegionStatus.PENDING }

    fun toReceipt() = MeetingAnalysisReceipt(
        schemaVersion,
        status,
        requestId,
        runId,
        noteId,
        projectId,
        inputVersion,
        requestedRegions,
        regions.map { MeetingRegionReceipt(it.region, it.status) },
    )

    fun results(): Map<MeetingAnalysisRegion, JsonNode> = regions.filter {
        it.status == MeetingRegionStatus.SUCCEEDED
    }.associate { it.region to requireNotNull(it.result) }

    data class Region(
        val region: MeetingAnalysisRegion,
        val status: MeetingRegionStatus,
        val resultVersion: String? = null,
        @field:Valid val error: Error? = null,
        @param:JsonSetter(nulls = Nulls.FAIL) val result: JsonNode? = null,
    ) {
        @JsonIgnore
        @AssertTrue
        fun isPendingBare() = status != MeetingRegionStatus.PENDING || (resultVersion == null && error == null)

        @JsonIgnore
        @AssertTrue
        fun isSucceededVersioned() = status != MeetingRegionStatus.SUCCEEDED || resultVersion != null

        @JsonIgnore
        @AssertTrue
        fun isSucceededErrorFree() = status != MeetingRegionStatus.SUCCEEDED || error == null

        @JsonIgnore
        @AssertTrue
        fun isFailedUnversioned() = status != MeetingRegionStatus.FAILED || resultVersion == null

        @JsonIgnore
        @AssertTrue
        fun isFailedWithError() = status != MeetingRegionStatus.FAILED || error != null

        @JsonIgnore
        @AssertTrue
        fun isResultOnlyOnSuccess() = status == MeetingRegionStatus.SUCCEEDED || result == null
    }

    data class Error(@field:NotBlank val code: String, @field:NotBlank val message: String)
}
