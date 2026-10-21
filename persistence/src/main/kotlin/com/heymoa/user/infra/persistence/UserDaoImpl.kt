package com.heymoa.user.infra.persistence

import com.heymoa.user.application.UserDao
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class UserDaoImpl(private val queryFactory: JPAQueryFactory) : UserDao {
    override fun findCurrentUserInfo(userId: String): CurrentUserInfoProjection? = queryFactory
        .select(
            QCurrentUserInfoRow(
                userEntity.id,
                userEntity.name,
                userEntity.email,
                userEntity.image,
                userEntity.language,
            ),
        )
        .from(userEntity)
        .where(userEntity.id.eq(userId))
        .fetchOne()
        ?.toProjection()
}
