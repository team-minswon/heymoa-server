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

/**
 * AI 실행 영수증의 전송 형태. 종결 callback 과 보관한 callback 원문 두 경로가 같은 모양이라 한 벌만 둔다.
 * 형식 규칙은 validator 애노테이션이고, 깨지면 그 필드 경로가 거절 로그에 남는다.
 *
 * 판([schemaVersion])이 없으면 옛 모양이라 요청 식별 칸을 함께 싣습니다. 판 2 에는 그 칸이 없고 경로의 요청 행이 대신합니다.
 */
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

    /** 중간 콜백은 정해진 영역만 싣습니다. 계약에 대기 중인 영역의 본문은 없습니다. */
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

    /** 성공 영역의 결과 본문. callback 에만 실린다. */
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
