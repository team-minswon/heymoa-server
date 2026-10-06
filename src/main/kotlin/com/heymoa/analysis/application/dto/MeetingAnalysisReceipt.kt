package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus

/** AI 가 보낸 실행 영수증. 형식 검사는 wire 를 읽는 쪽이 끝내고 여기는 서버가 읽는 사실만 든다. */
data class MeetingAnalysisReceipt(
    /** 없으면 옛 모양이고 아래의 요청 식별 칸 넷이 있습니다. 판 2 에는 그 넷이 없습니다. */
    val schemaVersion: Int?,
    val status: MeetingAnalysisStatus,
    val requestId: String?,
    val runId: String,
    val noteId: String?,
    val projectId: String?,
    val inputVersion: String,
    val requestedRegions: List<MeetingAnalysisRegion>?,
    val regions: List<MeetingRegionReceipt>,
) {
    /** RELATIONS 가 성공했으면 검토본을 만들고 검토할 수 있다. */
    val relationsSucceeded: Boolean
        get() = regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.SUCCEEDED
        }
}
