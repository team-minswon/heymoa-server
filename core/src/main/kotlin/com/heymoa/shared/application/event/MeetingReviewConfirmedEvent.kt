package com.heymoa.shared.application.event

/**
 * 회의 검토본이 확정됐다 — 분석 흐름이 `CONFIRMED` 가 되는 순간이다 (APP-1331). 확정 트랜잭션 안에서 내고, 이벤트 스트림
 * 힌트는 커밋 뒤에 나간다. 같은 요청의 재생(이미 확정된 결과를 돌려주는 것)은 내지 않는다.
 */
data class MeetingReviewConfirmedEvent(val noteId: String)
