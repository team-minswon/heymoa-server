package com.heymoa.analysis.domain

/**
 * 분석 항목의 종류. 요약 화면의 섹션이자 heymoa-ai 콜백의 발신 단위다.
 *
 * 선언 순서가 응답의 섹션 순서다 — 서버가 `OVERVIEW → ACTION_ITEM → DECISION`으로 고정해 내려주고
 * 웹은 순서를 다시 세우지 않는다. `kind`가 VARCHAR라 문자열 정렬은 이 순서와 다르다.
 */
enum class MeetingItemKind {
    OVERVIEW,
    ACTION_ITEM,
    DECISION,
}
