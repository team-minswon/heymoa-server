package com.heymoa.analysis.domain

/** 대체 제안은 [END]·[KEEP], 업무 변경은 [APPLY]·[KEEP]입니다. [APPLIED]는 이미 적용한 옛 이력입니다. */
enum class MeetingSuggestionDecision {
    END,
    KEEP,
    APPLIED,
    APPLY,
}
