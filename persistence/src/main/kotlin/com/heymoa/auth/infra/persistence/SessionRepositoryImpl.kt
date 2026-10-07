package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.SessionRepository
import com.heymoa.auth.domain.Session
import org.springframework.stereotype.Repository

@Repository
class SessionRepositoryImpl(private val sessionJpaRepository: SessionJpaRepository) : SessionRepository {
    override fun save(session: Session): Session = sessionJpaRepository.save(session)
    override fun findByTokenForUpdate(token: String): Session? = sessionJpaRepository.findByTokenForUpdate(token)

    override fun findByPreviousTokenForUpdate(previousToken: String): Session? =
        sessionJpaRepository.findByPreviousTokenForUpdate(previousToken)
}
