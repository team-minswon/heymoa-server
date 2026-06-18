package com.realillust.auth.application

import com.realillust.auth.domain.Session

interface SessionRepository {
    fun save(session: Session): Session

    fun findByToken(token: String): Session?

    fun findByTokenForUpdate(token: String): Session?

    fun delete(session: Session)
}
