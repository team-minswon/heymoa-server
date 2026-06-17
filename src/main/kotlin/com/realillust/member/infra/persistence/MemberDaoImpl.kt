package com.realillust.member.infra.persistence

import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.member.application.MemberDao
import org.springframework.stereotype.Repository

@Repository
class MemberDaoImpl(
    private val queryFactory: JPAQueryFactory,
): MemberDao
