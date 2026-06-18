package com.realillust.auth.application

import com.realillust.auth.domain.Session

interface SessionRepository {
    fun save(session: Session): Session

    fun findByRefreshTokenHash(refreshTokenHash: String): Session?

    fun findByRefreshTokenHashForUpdate(refreshTokenHash: String): Session?

    fun delete(session: Session)
}
