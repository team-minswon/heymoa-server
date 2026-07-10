package com.heymoa.user.infra.persistence

import com.heymoa.onboarding.domain.QOnboardingProfile.Companion.onboardingProfile
import com.heymoa.user.application.UserDao
import com.heymoa.user.application.dto.QUserMeResult
import com.heymoa.user.application.dto.UserMeResult
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class UserDaoImpl(private val queryFactory: JPAQueryFactory) : UserDao {
    override fun findMeById(userId: Long): UserMeResult? {
        val onboardingCompleted = CaseBuilder()
            .`when`(onboardingProfile.completedAt.isNotNull)
            .then(true)
            .otherwise(false)

        return queryFactory
            .select(
                QUserMeResult(
                    user.id,
                    user.email,
                    user.name,
                    user.image,
                    onboardingCompleted,
                ),
            )
            .from(user)
            .leftJoin(onboardingProfile).on(onboardingProfile.userId.eq(user.id))
            .where(user.id.eq(userId))
            .fetchOne()
    }
}
