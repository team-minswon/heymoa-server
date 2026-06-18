package com.realillust.auth.application

import com.realillust.auth.domain.Session
import java.time.Instant

interface SessionRepository {
    fun save(session: Session): Session

    fun findByRefreshTokenHash(refreshTokenHash: String): Session?

    fun findByRefreshTokenHashForUpdate(refreshTokenHash: String): Session?

    fun findActiveBySessionFamilyId(sessionFamilyId: String, now: Instant): List<Session>
}
