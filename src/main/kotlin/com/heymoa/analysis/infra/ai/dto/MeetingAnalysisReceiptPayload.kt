package com.heymoa.analysis.infra.ai.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.dto.MeetingRegionError
import com.heymoa.analysis.application.dto.MeetingRegionReceipt
import com.heymoa.analysis.application.dto.MeetingRetainedResult
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.common.presentation.api.validation.Tsid
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty

/**
 * AI 실행 영수증의 전송 형태. AI 접수 응답, 종결 callback, 보관한 callback 원문 세 경로가 같은 모양이라 한 벌만 둔다.
 * 형식 규칙은 validator 애노테이션이고 메시지가 [com.heymoa.analysis.domain.MeetingAnalysisRejectReason] 코드다.
 */
data class MeetingAnalysisReceiptPayload(
    @field:Tsid(message = "IDENTIFIER_INVALID") val requestId: String,
    @field:Tsid(message = "IDENTIFIER_INVALID") val runId: String,
    @field:Tsid(message = "IDENTIFIER_INVALID") val noteId: String,
    @field:Tsid(message = "IDENTIFIER_INVALID") val projectId: String,
    @field:NotBlank(message = "INPUT_VERSION_BLANK") val inputVersion: String,
    @param:JsonProperty(required = true) @field:Tsid(message = "PREVIOUS_RUN_INVALID") val previousRunId: String?,
    val status: MeetingAnalysisStatus,
    @field:NotEmpty(message = "REQUESTED_REGIONS_EMPTY") val requestedRegions: List<MeetingAnalysisRegion>,
    @field:Valid val regions: List<Region>,
    @field:Valid val retainedResults: List<Retained>,
) {
    @JsonIgnore
    @AssertTrue(message = "REQUESTED_REGIONS_DUPLICATED")
    fun isRequestedRegionsDistinct() = requestedRegions.distinct().size == requestedRegions.size

    @JsonIgnore
    @AssertTrue(message = "REGIONS_MISMATCH")
    fun isRegionsMatchingRequested() = regions.map { it.region } == requestedRegions

    @JsonIgnore
    @AssertTrue(message = "TERMINAL_WITH_PENDING")
    fun isTerminalSettled() =
        status != MeetingAnalysisStatus.TERMINAL || regions.none { it.status == MeetingRegionStatus.PENDING }

    @JsonIgnore
    @AssertTrue(message = "RETAINED_DUPLICATED")
    fun isRetainedDistinct() = retainedResults.map { it.region }.distinct().size == retainedResults.size

    @JsonIgnore
    @AssertTrue(message = "RETAINED_OVERLAPS_REQUESTED")
    fun isRetainedOutsideRequested() = retainedResults.none { it.region in requestedRegions }

    fun toReceipt() = MeetingAnalysisReceipt(
        requestId, runId, noteId, projectId, inputVersion, previousRunId, status, requestedRegions,
        regions.map {
            MeetingRegionReceipt(
                it.region,
                it.status,
                it.resultVersion,
                it.error?.let { e ->
                    MeetingRegionError(e.code, e.message)
                },
            )
        },
        retainedResults.map { MeetingRetainedResult(it.region, it.runId, it.resultVersion) },
    )

    /** 성공 영역의 결과 본문. callback 에만 실린다. */
    fun results(): Map<MeetingAnalysisRegion, JsonNode> = regions.filter {
        it.status == MeetingRegionStatus.SUCCEEDED
    }.associate { it.region to requireNotNull(it.result) }

    data class Region(
        val region: MeetingAnalysisRegion,
        val status: MeetingRegionStatus,
        @field:Tsid(message = "SUCCEEDED_WITHOUT_VERSION") val resultVersion: String? = null,
        @field:Valid val error: Error? = null,
        @param:JsonSetter(nulls = Nulls.FAIL) val result: JsonNode? = null,
    ) {
        @JsonIgnore
        @AssertTrue(message = "PENDING_WITH_PAYLOAD")
        fun isPendingBare() = status != MeetingRegionStatus.PENDING || (resultVersion == null && error == null)

        @JsonIgnore
        @AssertTrue(message = "SUCCEEDED_WITHOUT_VERSION")
        fun isSucceededVersioned() = status != MeetingRegionStatus.SUCCEEDED || resultVersion != null

        @JsonIgnore
        @AssertTrue(message = "SUCCEEDED_WITH_ERROR")
        fun isSucceededErrorFree() = status != MeetingRegionStatus.SUCCEEDED || error == null

        @JsonIgnore
        @AssertTrue(message = "FAILED_WITH_VERSION")
        fun isFailedUnversioned() = status != MeetingRegionStatus.FAILED || resultVersion == null

        @JsonIgnore
        @AssertTrue(message = "FAILED_WITHOUT_ERROR")
        fun isFailedWithError() = status != MeetingRegionStatus.FAILED || error != null

        @JsonIgnore
        @AssertTrue(message = "RESULT_ON_NON_SUCCESS")
        fun isResultOnlyOnSuccess() = status == MeetingRegionStatus.SUCCEEDED || result == null
    }

    data class Error(
        @field:NotBlank(message = "ERROR_CODE_BLANK") val code: String,
        @field:NotBlank(message = "ERROR_MESSAGE_BLANK") val message: String,
    )

    data class Retained(
        val region: MeetingAnalysisRegion,
        @field:Tsid(message = "RETAINED_RUN_INVALID") val runId: String,
        @field:Tsid(message = "RETAINED_VERSION_INVALID") val resultVersion: String,
    )
}
