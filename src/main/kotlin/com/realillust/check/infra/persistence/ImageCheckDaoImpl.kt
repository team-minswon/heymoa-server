package com.realillust.check.infra.persistence

import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ImageCheckDaoImpl(
    private val queryFactory: JPAQueryFactory,
)
