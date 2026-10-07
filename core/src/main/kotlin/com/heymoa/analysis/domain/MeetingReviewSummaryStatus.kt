package com.heymoa.analysis.domain

/** 회의 요약 조회의 상태. 분석 요청이 없거나 callback 전이거나 SUMMARY 를 요청하지 않았으면 [NOT_AVAILABLE] 이다. */
enum class MeetingReviewSummaryStatus {
    SUCCEEDED,
    FAILED,
    NOT_AVAILABLE,
}
