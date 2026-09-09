package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.common.domain.reject
import io.hypersistence.tsid.TSID

enum class MeetingAnalysisRegion { RELATIONS, EVALUATION }
enum class MeetingAnalysisStatus { ACCEPTED, RUNNING, TERMINAL }
enum class MeetingRegionStatus { PENDING, SUCCEEDED, FAILED }

data class MeetingAnalysisReceipt(
    val requestId: String,
    val runId: String,
    val noteId: String,
    val projectId: String,
    val inputVersion: String,
    val previousRunId: String?,
    val status: MeetingAnalysisStatus,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val regions: List<MeetingRegionReceipt>,
    val retainedResults: List<MeetingRetainedResult>,
) {
    init {
        reject(
            "식별자 형식" to listOf(requestId, runId, noteId, projectId).any { !TSID.isValid(it) },
            "이전 실행 형식" to (previousRunId?.let { !TSID.isValid(it) } == true),
            "입력 버전 공백" to inputVersion.isBlank(),
            "요청 영역 없음" to requestedRegions.isEmpty(),
            "요청 영역 중복" to (requestedRegions.distinct().size != requestedRegions.size),
            "영역 결과가 요청 영역과 다름" to (regions.map { it.region } != requestedRegions),
            "종결인데 대기 영역" to
                (status == MeetingAnalysisStatus.TERMINAL && regions.any { it.status == MeetingRegionStatus.PENDING }),
            "보존 결과 중복" to (retainedResults.map { it.region }.distinct().size != retainedResults.size),
            "보존 결과가 요청 영역과 겹침" to retainedResults.any { it.region in requestedRegions },
        ) { MeetingAnalysisResultInvalidException(it) }
    }
}

data class MeetingRegionReceipt(
    val region: MeetingAnalysisRegion,
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val error: MeetingRegionError?,
) {
    init {
        reject(
            "대기 영역에 결과·오류" to (status == MeetingRegionStatus.PENDING && (resultVersion != null || error != null)),
            "성공 영역의 결과 판 없음" to
                (status == MeetingRegionStatus.SUCCEEDED && (resultVersion == null || !TSID.isValid(resultVersion))),
            "성공 영역에 오류" to (status == MeetingRegionStatus.SUCCEEDED && error != null),
            "실패 영역에 결과 판" to (status == MeetingRegionStatus.FAILED && resultVersion != null),
            "실패 영역의 오류 없음" to (status == MeetingRegionStatus.FAILED && error == null),
        ) { MeetingAnalysisResultInvalidException(it) }
    }
}

data class MeetingRegionError(val code: String, val message: String) {
    init {
        reject("오류 코드 공백" to code.isBlank(), "오류 메시지 공백" to message.isBlank()) {
            MeetingAnalysisResultInvalidException(it)
        }
    }
}

data class MeetingRetainedResult(val region: MeetingAnalysisRegion, val runId: String, val resultVersion: String) {
    init {
        reject("보존 실행 형식" to !TSID.isValid(runId), "보존 결과 판 형식" to !TSID.isValid(resultVersion)) {
            MeetingAnalysisResultInvalidException(it)
        }
    }
}
