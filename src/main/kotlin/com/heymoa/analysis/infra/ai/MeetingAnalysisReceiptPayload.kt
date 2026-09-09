package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionError
import com.heymoa.analysis.domain.MeetingRegionReceipt
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingRetainedResult
import com.heymoa.common.domain.reject
import io.hypersistence.tsid.TSID

/**
 * AI 실행 영수증의 전송 형태. AI 접수 응답, 종결 callback, 보관한 callback 원문 세 경로가 같은 모양이라 한 벌만 둔다.
 * 형식 검사는 여기서 끝나고 [toReceipt] 이후는 사실만 남는다.
 */
data class MeetingAnalysisReceiptPayload(
    val requestId: String,
    val runId: String,
    val noteId: String,
    val projectId: String,
    val inputVersion: String,
    @param:JsonProperty(required = true) val previousRunId: String?,
    val status: MeetingAnalysisStatus,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val regions: List<Region>,
    val retainedResults: List<Retained>,
) {
    init {
        reject(
            MeetingAnalysisRejectReason.IDENTIFIER_INVALID to
                listOf(requestId, runId, noteId, projectId).any { !TSID.isValid(it) },
            MeetingAnalysisRejectReason.PREVIOUS_RUN_INVALID to (previousRunId?.let { !TSID.isValid(it) } == true),
            MeetingAnalysisRejectReason.INPUT_VERSION_BLANK to inputVersion.isBlank(),
            MeetingAnalysisRejectReason.REQUESTED_REGIONS_EMPTY to requestedRegions.isEmpty(),
            MeetingAnalysisRejectReason.REQUESTED_REGIONS_DUPLICATED to
                (requestedRegions.distinct().size != requestedRegions.size),
            MeetingAnalysisRejectReason.REGIONS_MISMATCH to (regions.map { it.region } != requestedRegions),
            MeetingAnalysisRejectReason.TERMINAL_WITH_PENDING to
                (status == MeetingAnalysisStatus.TERMINAL && regions.any { it.status == MeetingRegionStatus.PENDING }),
            MeetingAnalysisRejectReason.RETAINED_DUPLICATED to
                (retainedResults.map { it.region }.distinct().size != retainedResults.size),
            MeetingAnalysisRejectReason.RETAINED_OVERLAPS_REQUESTED to
                retainedResults.any { it.region in requestedRegions },
        ) { MeetingAnalysisResultInvalidException(it) }
    }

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
        val resultVersion: String? = null,
        val error: Error? = null,
        @param:JsonSetter(nulls = Nulls.FAIL) val result: JsonNode? = null,
    ) {
        init {
            reject(
                MeetingAnalysisRejectReason.PENDING_WITH_PAYLOAD to
                    (status == MeetingRegionStatus.PENDING && (resultVersion != null || error != null)),
                MeetingAnalysisRejectReason.SUCCEEDED_WITHOUT_VERSION to
                    (
                        status == MeetingRegionStatus.SUCCEEDED && (
                            resultVersion == null || !TSID.isValid(
                                resultVersion,
                            )
                            )
                        ),
                MeetingAnalysisRejectReason.SUCCEEDED_WITH_ERROR to
                    (status == MeetingRegionStatus.SUCCEEDED && error != null),
                MeetingAnalysisRejectReason.FAILED_WITH_VERSION to
                    (status == MeetingRegionStatus.FAILED && resultVersion != null),
                MeetingAnalysisRejectReason.FAILED_WITHOUT_ERROR to
                    (status == MeetingRegionStatus.FAILED && error == null),
                MeetingAnalysisRejectReason.RESULT_ON_NON_SUCCESS to
                    (status != MeetingRegionStatus.SUCCEEDED && result != null),
            ) { MeetingAnalysisResultInvalidException(it) }
        }
    }

    data class Error(val code: String, val message: String) {
        init {
            reject(
                MeetingAnalysisRejectReason.ERROR_CODE_BLANK to code.isBlank(),
                MeetingAnalysisRejectReason.ERROR_MESSAGE_BLANK to message.isBlank(),
            ) { MeetingAnalysisResultInvalidException(it) }
        }
    }

    data class Retained(val region: MeetingAnalysisRegion, val runId: String, val resultVersion: String) {
        init {
            reject(
                MeetingAnalysisRejectReason.RETAINED_RUN_INVALID to !TSID.isValid(runId),
                MeetingAnalysisRejectReason.RETAINED_VERSION_INVALID to !TSID.isValid(resultVersion),
            ) { MeetingAnalysisResultInvalidException(it) }
        }
    }
}
