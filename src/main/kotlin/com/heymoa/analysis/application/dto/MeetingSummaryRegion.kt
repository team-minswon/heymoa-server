package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRegionStatus

/** 보관한 callback 의 SUMMARY 영역. 결과와 결과 판은 성공일 때만 있다. */
data class MeetingSummaryRegion(
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val result: MeetingSummaryResult?,
)
