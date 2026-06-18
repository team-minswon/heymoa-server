package com.realillust.auth.infra.persistence

import com.realillust.auth.application.SessionRepository
import com.realillust.auth.domain.Session
import org.springframework.stereotype.Repository

@Repository
class SessionRepositoryImpl(
    private val sessionJpaRepository: SessionJpaRepository,
) : SessionRepository {

    override fun save(session: Session): Session {
        return sessionJpaRepository.save(session)
    }

    override fun findByToken(token: String): Session? {
        return sessionJpaRepository.findByToken(token)
    }

    override fun findByTokenForUpdate(token: String): Session? {
        return sessionJpaRepository.findByTokenForUpdate(token)
    }

    override fun delete(session: Session) {
        sessionJpaRepository.delete(session)
    }
}
