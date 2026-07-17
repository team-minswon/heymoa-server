package com.heymoa.user.infra.persistence

import com.heymoa.user.domain.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface UserJpaRepository : JpaRepository<User, String> {
    @Query("select (count(u) > 0) from User u where lower(trim(u.email)) = :email")
    fun existsByNormalizedEmail(email: String): Boolean
}
