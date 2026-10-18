package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewTaskChange

/** 분석 제안 하나에 대한 선택의 변경. 제안은 대상 ID 로 가리키고, `decision` 이 null 이면 선택을 지운다. */
data class DecisionChange(
    val targetId: String,
    val decision: MeetingSuggestionDecision?,
    val taskChange: ReviewTaskChange? = null,
)
