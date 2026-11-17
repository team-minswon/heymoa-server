package com.heymoa.analysis.domain

/** 선언 순서가 응답의 섹션 순서입니다. 웹은 순서를 다시 세우지 않고, `kind` 가 VARCHAR 라 문자열 정렬은 이 순서와 다릅니다. */
enum class MeetingItemKind {
    OVERVIEW,
    ACTION_ITEM,
    DECISION,
}
