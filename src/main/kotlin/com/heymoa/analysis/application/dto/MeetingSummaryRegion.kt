package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRegionStatus

/**
 * 보관한 callback 의 SUMMARY 영역. 결과와 결과 판은 성공일 때만 있다. 성공이면 요약이 가리키는 관계를 풀 같은 callback 의
 * RELATIONS 결과도 담는다 — 수신이 SUMMARY 성공에 RELATIONS 성공을 요구한다.
 */
data class MeetingSummaryRegion(
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val result: MeetingSummaryResult?,
    val relations: MeetingRelationsResult?,
)
