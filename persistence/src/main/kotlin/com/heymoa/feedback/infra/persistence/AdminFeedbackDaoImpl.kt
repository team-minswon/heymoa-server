package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.AdminFeedbackDao
import com.heymoa.feedback.application.dto.AdminFeedbackProjection
import com.heymoa.feedback.infra.persistence.QFeedbackEntity.Companion.feedbackEntity
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AdminFeedbackDaoImpl(private val queryFactory: JPAQueryFactory) : AdminFeedbackDao {
    override fun findPage(
        answered: Boolean?,
        afterCreatedAt: Instant?,
        afterFeedbackId: String?,
        limit: Int,
    ): List<AdminFeedbackProjection> {
        val f = feedbackEntity
        val cursor = if (afterCreatedAt != null && afterFeedbackId != null) {
            f.createdAt.lt(afterCreatedAt).or(f.createdAt.eq(afterCreatedAt).and(f.id.lt(afterFeedbackId)))
        } else {
            null
        }
        return queryFactory
            .select(
                QAdminFeedbackRow(
                    f.id,
                    f.kind,
                    f.message,
                    f.createdAt,
                    f.answer,
                    f.answeredAt,
                    f.answerSeenAt,
                    f.userId,
                    userEntity.name,
                    userEntity.email,
                ),
            )
            .from(f)
            .leftJoin(userEntity).on(userEntity.id.eq(f.userId))
            .where(answered?.let { if (it) f.answer.isNotNull else f.answer.isNull }, cursor)
            .orderBy(f.createdAt.desc(), f.id.desc())
            .limit(limit.toLong())
            .fetch()
            .map(AdminFeedbackRow::toProjection)
    }
}
