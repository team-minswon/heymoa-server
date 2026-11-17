package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.SessionRepository
import com.heymoa.auth.domain.Session
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class SessionRepositoryImpl(private val sessionJpaRepository: SessionJpaRepository) : SessionRepository {
    override fun save(session: Session): Session {
        val entity = session.id
            ?.let { id -> requireNotNull(sessionJpaRepository.findByIdOrNull(id)) { "세션이 없습니다: id=$id" } }
            ?.also { it.reflect(session) }
            ?: SessionEntity.from(session)
        return sessionJpaRepository.save(entity).toDomain()
    }

    override fun findByTokenForUpdate(token: String): Session? =
        sessionJpaRepository.findByTokenForUpdate(token)?.toDomain()

    override fun findByPreviousTokenForUpdate(previousToken: String): Session? =
        sessionJpaRepository.findByPreviousTokenForUpdate(previousToken)?.toDomain()

    override fun revokeAllByUserId(userId: String, now: java.time.Instant): Int =
        sessionJpaRepository.revokeAllByUserId(userId, now)
}
