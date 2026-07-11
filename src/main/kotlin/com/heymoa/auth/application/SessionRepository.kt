package com.heymoa.auth.application

import com.heymoa.auth.domain.Session

interface SessionRepository {
    fun save(session: Session): Session
    fun findByTokenForUpdate(token: String): Session?
}
