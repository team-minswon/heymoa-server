package com.heymoa.user.infra.persistence

import com.heymoa.user.domain.User
import org.springframework.data.jpa.repository.JpaRepository

interface UserJpaRepository : JpaRepository<User, String> {
    fun findByEmail(email: String): User?
}
