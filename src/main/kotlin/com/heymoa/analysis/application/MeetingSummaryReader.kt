package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingSummaryRegion

/** 보관한 회의 분석 콜백 원문에서 SUMMARY 를 읽습니다. 원문은 수신이 모양과 짝을 검사한 것이 정본입니다. */
interface MeetingSummaryReader {
    /** SUMMARY 영역의 상태와 결과. 요청에 SUMMARY 가 없었으면 null. */
    fun summary(callbackBody: String): MeetingSummaryRegion?

    /** SUMMARY 가 성공했으면 헤드라인과 리드 문장을 한 줄씩 담은 글, 아니면 null. */
    fun overview(callbackBody: String): String?
}
