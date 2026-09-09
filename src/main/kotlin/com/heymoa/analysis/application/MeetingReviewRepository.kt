package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingReview

interface MeetingReviewRepository {
    fun findByNoteId(noteId: String): MeetingReview?
    fun findByNoteIdForUpdate(noteId: String): MeetingReview?
    fun save(review: MeetingReview): MeetingReview
}
