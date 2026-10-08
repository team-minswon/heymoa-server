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

    /**
     * id 가 없으면 새 검토본이고, 있으면 저장된 행을 읽어 판·확정·항목의 바뀐 것을 반영한다. 항목은 모델에 있는 것만 남는다.
     * 반환값은 id 와 감사 시각이 채워진 모델이다.
     */
    override fun save(review: MeetingReview): MeetingReview {
        val entity = review.id
            ?.let { id -> requireNotNull(jpa.findByIdOrNull(id)) { "검토본이 없습니다: id=$id" } }
            ?.also { it.reflect(review) }
            ?: MeetingReviewEntity.from(review)
        return jpa.save(entity).toDomain()
    }
}
