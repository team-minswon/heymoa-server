package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class MeetingReviewRepositoryImpl(private val jpa: MeetingReviewJpaRepository) : MeetingReviewRepository {
    override fun findByNoteId(noteId: String): MeetingReview? = jpa.findByNoteId(noteId)?.toDomain()
    override fun existsByNoteId(noteId: String): Boolean = jpa.existsByNoteId(noteId)
    override fun findByNoteIdForUpdate(noteId: String): MeetingReview? = jpa.findByNoteIdForUpdate(noteId)?.toDomain()

    override fun save(review: MeetingReview): MeetingReview {
        val entity = review.id
            ?.let { id -> requireNotNull(jpa.findByIdOrNull(id)) { "검토본이 없습니다: id=$id" } }
            ?.also { it.reflect(review) }
            ?: MeetingReviewEntity.from(review)
        return jpa.save(entity).toDomain()
    }
}
