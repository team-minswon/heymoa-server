package com.heymoa.shared.application

interface MeetingReviewLifecycle {
    fun saved(noteId: String, reviewId: String, revision: Long)

    fun enriched(noteId: String, reviewId: String, itemCount: Int, revision: Long)

    fun enrichmentSkipped(noteId: String, reviewId: String, reason: String)
}
