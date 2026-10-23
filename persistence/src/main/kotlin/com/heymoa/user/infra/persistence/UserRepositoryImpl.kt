package com.heymoa.user.infra.persistence

import com.heymoa.shared.domain.Language
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class UserRepositoryImpl(private val userJpaRepository: UserJpaRepository) : UserRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다. */
    override fun save(user: User): User {
        val entity = user.id
            ?.let { id -> requireNotNull(userJpaRepository.findByIdOrNull(id)) { "사용자가 없습니다: id=$id" } }
            ?.also { it.reflect(user) }
            ?: UserEntity.from(user)
        return userJpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): User? = userJpaRepository.findByIdOrNull(id)?.toDomain()
    override fun findByEmail(email: String): User? = userJpaRepository.findByEmailLower(email)?.toDomain()
    override fun count(): Long = userJpaRepository.count()

    override fun markFirstRecording(userId: String, at: Instant): Boolean =
        userJpaRepository.markFirstRecording(userId, at) == 1

    override fun changeLanguage(userId: String, language: Language): Boolean =
        userJpaRepository.changeLanguage(userId, language.code) == 1

    override fun findAllByIdIn(ids: Collection<String>): List<User> =
        userJpaRepository.findAllById(ids).map { it.toDomain() }

    override fun isActive(id: String): Boolean = userJpaRepository.existsByIdAndDeletedAtIsNull(id)

    override fun markDeleted(id: String, now: Instant): Boolean = userJpaRepository.markDeleted(id, now) == 1
}
