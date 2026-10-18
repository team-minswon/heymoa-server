package com.heymoa.workspace.infra.persistence

import com.querydsl.core.types.dsl.Expressions
import com.querydsl.core.types.dsl.StringExpression
import com.querydsl.core.types.dsl.StringPath

/**
 * 워크스페이스 안에서 보이는 사람 이름(APP-1204). 멤버십의 표시 이름이 있으면 그것, 없으면 계정 이름입니다.
 * 멤버십은 `leftJoin` 으로 붙입니다 — 떠난 사람의 지난 기록이 이름째 사라지면 안 됩니다.
 * 임시 참여자 이름까지 이어 쓰는 자리는 [orGuest] 를 씁니다.
 */
object MemberNameExpressions {
    fun effective(member: QWorkspaceMemberEntity, accountName: StringPath): StringExpression =
        Expressions.stringTemplate("coalesce({0}, {1})", member.displayName, accountName)

    fun orGuest(member: QWorkspaceMemberEntity, accountName: StringPath, guestName: StringPath): StringExpression =
        Expressions.stringTemplate("coalesce({0}, {1}, {2})", member.displayName, accountName, guestName)
}
