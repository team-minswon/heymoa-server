package com.realillust.user.infra.persistence

import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.user.application.UserDao
import org.springframework.stereotype.Repository

@Repository
class UserDaoImpl(
    private val queryFactory: JPAQueryFactory,
) : UserDao
