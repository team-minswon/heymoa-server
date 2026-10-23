package com.heymoa.auth.application

import com.heymoa.auth.domain.Session

interface SessionRepository {
    fun save(session: Session): Session
    fun findByTokenForUpdate(token: String): Session?
    fun findByPreviousTokenForUpdate(previousToken: String): Session?

    /** 그 사용자의 살아 있는 세션을 모두 폐기한다(탈퇴, APP-1378). refresh 가 곧바로 거절된다. 폐기한 수를 돌려준다. */
    fun revokeAllByUserId(userId: String, now: java.time.Instant): Int
}
