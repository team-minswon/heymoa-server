package com.heymoa.user.infra.persistence

import com.heymoa.user.application.UserDao
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.application.dto.QCurrentUserInfoProjection
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class UserDaoImpl(private val queryFactory: JPAQueryFactory) : UserDao {
    override fun findCurrentUserInfo(userId: String): CurrentUserInfoProjection? = queryFactory
        .select(
            QCurrentUserInfoProjection(
                user.id,
                user.name,
                user.email,
                user.image,
            ),
        )
        .from(user)
        .where(user.id.eq(userId))
        .fetchOne()
}
