package com.heymoa.workspace.infra.persistence

import com.querydsl.core.types.dsl.Expressions
import com.querydsl.core.types.dsl.StringExpression
import com.querydsl.core.types.dsl.StringPath

object MemberNameExpressions {
    fun effective(member: QWorkspaceMemberEntity, accountName: StringPath): StringExpression =
        Expressions.stringTemplate("coalesce({0}, {1})", member.displayName, accountName)

    fun orGuest(member: QWorkspaceMemberEntity, accountName: StringPath, guestName: StringPath): StringExpression =
        Expressions.stringTemplate("coalesce({0}, {1}, {2})", member.displayName, accountName, guestName)
}
