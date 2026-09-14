package com.heymoa.analysis.domain

/** 분석 제안에 사람이 고른 선택. 대체 제안은 [END]·[KEEP], 기존 할 일 변경 제안은 [APPLIED]·[KEEP] 만 받는다. */
enum class MeetingSuggestionDecision {
    END,
    KEEP,
    APPLIED,
}
