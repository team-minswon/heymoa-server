package com.heymoa.analysis.application

/** 보관한 회의 분석 콜백 원문에서 SUMMARY 서술을 꺼냅니다. SUMMARY 는 모양을 검사하지 않고 원문을 정본으로 둡니다. */
interface MeetingSummaryReader {
    /** SUMMARY 가 성공했으면 헤드라인과 리드 문장을 한 줄씩 담은 글, 아니면 null. */
    fun overview(callbackBody: String): String?
}
