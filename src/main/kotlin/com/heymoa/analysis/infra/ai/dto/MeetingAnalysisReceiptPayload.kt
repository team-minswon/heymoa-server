package com.heymoa.analysis.infra.ai.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.dto.MeetingRegionReceipt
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
 * 형식 규칙은 validator 애노테이션이고, 깨지면 그 필드 경로가 거절 로그에 남는다.
 */
data class MeetingAnalysisReceiptPayload(
    @field:Tsid val requestId: String,
    @field:Tsid val runId: String,
    @field:Tsid val noteId: String,
    @field:Tsid val projectId: String,
    @field:NotBlank val inputVersion: String,
    val status: MeetingAnalysisStatus,
    @field:NotEmpty val requestedRegions: List<MeetingAnalysisRegion>,
    @field:Valid val regions: List<Region>,
) {
    @JsonIgnore
    @AssertTrue
    fun isRequestedRegionsDistinct() = requestedRegions.distinct().size == requestedRegions.size

    @JsonIgnore
    @AssertTrue
    fun isRegionsMatchingRequested() = regions.map { it.region } == requestedRegions

    @JsonIgnore
    @AssertTrue
    fun isTerminalSettled() =
        status != MeetingAnalysisStatus.TERMINAL || regions.none { it.status == MeetingRegionStatus.PENDING }

    fun toReceipt() = MeetingAnalysisReceipt(
        requestId,
        runId,
        noteId,
        projectId,
        inputVersion,
        requestedRegions,
        regions.map { MeetingRegionReceipt(it.region, it.status) },
    )

    /** 성공 영역의 결과 본문. callback 에만 실린다. */
    fun results(): Map<MeetingAnalysisRegion, JsonNode> = regions.filter {
        it.status == MeetingRegionStatus.SUCCEEDED
    }.associate { it.region to requireNotNull(it.result) }

    data class Region(
        val region: MeetingAnalysisRegion,
        val status: MeetingRegionStatus,
        @field:Tsid val resultVersion: String? = null,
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
