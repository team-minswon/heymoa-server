package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.SessionRepository
import com.heymoa.auth.domain.Session
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class SessionRepositoryImpl(private val sessionJpaRepository: SessionJpaRepository) : SessionRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 읽어 오는 행이 `findByTokenForUpdate` 로 이미 잠겨 영속 컨텍스트에 있으면 그 인스턴스를 그대로 갱신한다.
     */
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
