package com.heymoa.auth.application

import com.heymoa.auth.domain.Session

interface SessionRepository {
    fun save(session: Session): Session

    fun findByToken(token: String): Session?

    fun findByTokenForUpdate(token: String): Session?

    fun delete(session: Session)
}
