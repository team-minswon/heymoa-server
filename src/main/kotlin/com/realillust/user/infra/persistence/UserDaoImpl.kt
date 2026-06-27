package com.realillust.user.infra.persistence

import com.querydsl.core.types.Projections
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.onboarding.domain.QOnboardingProfile.Companion.onboardingProfile
import com.realillust.user.application.UserDao
import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.domain.QUser.Companion.user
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
                Projections.constructor(
                    UserMeResult::class.java,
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
