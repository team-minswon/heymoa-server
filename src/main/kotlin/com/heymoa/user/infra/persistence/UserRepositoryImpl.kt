package com.heymoa.user.infra.persistence

import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class UserRepositoryImpl(private val userJpaRepository: UserJpaRepository) : UserRepository {
    override fun save(user: User): User = userJpaRepository.save(user)
    override fun findById(id: String): User? = userJpaRepository.findByIdOrNull(id)
    override fun findByEmail(email: String): User? = userJpaRepository.findByEmailIgnoreCase(email)
    override fun findAllByIdIn(ids: Collection<String>): List<User> = userJpaRepository.findAllById(ids)
}
