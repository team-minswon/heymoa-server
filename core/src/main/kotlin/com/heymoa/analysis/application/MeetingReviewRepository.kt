package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingReview

interface MeetingReviewRepository {
    fun findByNoteId(noteId: String): MeetingReview?
    fun existsByNoteId(noteId: String): Boolean
    fun findByNoteIdForUpdate(noteId: String): MeetingReview?
    fun save(review: MeetingReview): MeetingReview
}
