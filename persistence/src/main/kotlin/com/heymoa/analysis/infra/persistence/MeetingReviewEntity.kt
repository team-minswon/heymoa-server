package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderBy
import jakarta.persistence.Table

@Entity
@Table(name = "meeting_reviews")
class MeetingReviewEntity private constructor(@Column(length = 13, updatable = false) val noteId: String?) :
    AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(length = 13)
    var approvalId: String? = null
        protected set

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "review_id", nullable = false, updatable = false)
    @OrderBy("itemId ASC")
    protected val records: MutableList<MeetingReviewItemEntity> = mutableListOf()

    fun reflect(review: MeetingReview) {
        revision = review.revision
        approvalId = review.approvalId
        val kept = review.itemRecords.map { it.itemId }.toSet()
        records.removeIf { it.itemId !in kept }
        val existing = records.associateBy { it.itemId }
        review.itemRecords.forEach { record ->
            existing[record.itemId]?.reflect(record) ?: records.add(MeetingReviewItemEntity.from(record))
        }
    }

    fun toDomain(): MeetingReview = MeetingReview.restore(
        id = requireNotNull(id) { "저장되지 않은 검토본 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = requireNotNull(noteId) { "회의에서 분리한 프로젝트 지식은 회의 검토본으로 조회할 수 없습니다" },
        revision = revision,
        approvalId = approvalId,
        records = records.map { it.toDomain() },
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(review: MeetingReview): MeetingReviewEntity =
            MeetingReviewEntity(review.noteId).also { it.reflect(review) }
    }
}
