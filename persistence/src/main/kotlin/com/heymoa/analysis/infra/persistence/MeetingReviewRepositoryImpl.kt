package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import org.springframework.stereotype.Repository

@Repository
class MeetingReviewRepositoryImpl(private val jpa: MeetingReviewJpaRepository) : MeetingReviewRepository {
    override fun findByNoteId(noteId: String): MeetingReview? = jpa.findByNoteId(noteId)
    override fun existsByNoteId(noteId: String): Boolean = jpa.existsByNoteId(noteId)
    override fun findByNoteIdForUpdate(noteId: String): MeetingReview? = jpa.findByNoteIdForUpdate(noteId)
    override fun save(review: MeetingReview): MeetingReview = jpa.save(review)
}
