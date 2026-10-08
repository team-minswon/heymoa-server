package com.heymoa.shared.application

/** 회의 검토본 저장 기록 포트. 구현(`MeetingReviewLifecycleLog`)은 로거를 선언해 제자리에 둔다. */
interface MeetingReviewLifecycle {
    fun saved(noteId: String, reviewId: String, revision: Long)

    fun enriched(noteId: String, reviewId: String, itemCount: Int, revision: Long)

    fun enrichmentSkipped(noteId: String, reviewId: String, reason: String)
}
