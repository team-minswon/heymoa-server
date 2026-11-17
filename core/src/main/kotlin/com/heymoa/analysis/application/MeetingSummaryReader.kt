package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingSummaryRegion

interface MeetingSummaryReader {
    /** SUMMARY 영역의 상태와 결과. 요청에 SUMMARY 가 없었으면 null 입니다. */
    fun summary(callbackBody: String): MeetingSummaryRegion?

    /** SUMMARY 가 성공했으면 헤드라인과 리드 문장을 한 줄씩 담은 글, 아니면 null 입니다. */
    fun overview(callbackBody: String): String?
}
