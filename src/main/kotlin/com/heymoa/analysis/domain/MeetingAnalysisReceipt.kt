package com.heymoa.analysis.domain

enum class MeetingAnalysisRegion { RELATIONS, EVALUATION }
enum class MeetingAnalysisStatus { ACCEPTED, RUNNING, TERMINAL }
enum class MeetingRegionStatus { PENDING, SUCCEEDED, FAILED }

/** AI 가 보낸 실행 영수증. 형식 검사는 wire 를 읽는 쪽(infra·presentation)이 끝내고 여기는 사실만 든다. */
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
)

data class MeetingRegionReceipt(
    val region: MeetingAnalysisRegion,
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val error: MeetingRegionError?,
)

data class MeetingRegionError(val code: String, val message: String)

data class MeetingRetainedResult(val region: MeetingAnalysisRegion, val runId: String, val resultVersion: String)
