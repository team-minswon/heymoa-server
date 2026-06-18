package com.realillust.user.infra.persistence

import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.springframework.stereotype.Repository
import kotlin.jvm.optionals.getOrNull

@Repository
class UserRepositoryImpl(
    private val userJpaRepository: UserJpaRepository
) : UserRepository {

    override fun save(user: User): User {
        return userJpaRepository.save(user)
    }

    override fun findById(id: String): User? {
        return userJpaRepository.findById(id).getOrNull()
    }
}
