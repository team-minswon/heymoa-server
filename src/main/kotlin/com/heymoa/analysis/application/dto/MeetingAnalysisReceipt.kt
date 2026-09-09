package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisStatus

/** AI 가 보낸 실행 영수증. 형식 검사는 wire 를 읽는 쪽이 끝내고 여기는 사실만 든다. */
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
