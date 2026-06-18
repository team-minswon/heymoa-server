package com.realillust.auth.infra.persistence

import com.realillust.auth.application.SessionRepository
import com.realillust.auth.domain.Session
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class SessionRepositoryImpl(
    private val sessionJpaRepository: SessionJpaRepository,
) : SessionRepository {

    override fun save(session: Session): Session {
        return sessionJpaRepository.save(session)
    }

    override fun findByRefreshTokenHash(refreshTokenHash: String): Session? {
        return sessionJpaRepository.findByRefreshTokenHash(refreshTokenHash)
    }

    override fun findByRefreshTokenHashForUpdate(refreshTokenHash: String): Session? {
        return sessionJpaRepository.findByRefreshTokenHashForUpdate(refreshTokenHash)
    }

    override fun findActiveBySessionFamilyId(sessionFamilyId: String, now: Instant): List<Session> {
        return sessionJpaRepository.findActiveBySessionFamilyId(sessionFamilyId, now)
    }
}
