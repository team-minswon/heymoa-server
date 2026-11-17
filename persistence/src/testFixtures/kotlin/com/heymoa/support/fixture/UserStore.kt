package com.heymoa.support.fixture

import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class UserStore(private val userRepository: UserRepository, private val userJpaRepository: UserJpaRepository) {
    fun save(user: User): User = userRepository.save(user)

    fun saveAndFlush(user: User): User = userRepository.save(user).also { userJpaRepository.flush() }

    fun findById(id: String): Optional<User> = Optional.ofNullable(userRepository.findById(id))

    fun findAll(): List<User> = userJpaRepository.findAll().map { it.toDomain() }

    fun deleteById(id: String) = userJpaRepository.deleteById(id)

    fun count(): Long = userJpaRepository.count()
}
