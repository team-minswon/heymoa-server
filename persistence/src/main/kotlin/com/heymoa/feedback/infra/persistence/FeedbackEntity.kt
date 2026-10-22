package com.heymoa.feedback.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 문의의 JPA 매핑이다. 답변 열은 답변 등록 쿼리(`FeedbackJpaRepository.registerAnswer`)로만 쓰고, 읽음 열은 일괄 갱신 쿼리로만 쓴다. */
@Entity
@Table(name = "feedbacks")
class FeedbackEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val kind: FeedbackKind,
    @Column(length = Feedback.MAX_MESSAGE_LENGTH, nullable = false, updatable = false)
    val message: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(insertable = false, updatable = false)
    val answer: String? = null

    @Column(insertable = false, updatable = false)
    val answeredAt: Instant? = null

    /** 읽음 처리 쿼리(`FeedbackJpaRepository.markAnswersSeen`)만 쓴다. */
    @Column(insertable = false, updatable = false)
    val answerSeenAt: Instant? = null

    fun toDomain(): Feedback = Feedback.restore(
        id = requireNotNull(id) { "저장되지 않은 문의 엔티티는 도메인 모델로 옮길 수 없습니다" },
        userId = userId,
        kind = kind,
        message = message,
        answer = answer,
        answeredAt = answeredAt,
        answerSeenAt = answerSeenAt,
        createdAt = createdAt,
    )

    companion object {
        fun from(feedback: Feedback): FeedbackEntity = FeedbackEntity(feedback.userId, feedback.kind, feedback.message)
    }
}
