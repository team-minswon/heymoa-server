package com.heymoa.user.infra.persistence

import com.heymoa.user.domain.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface UserJpaRepository : JpaRepository<User, String> {
    // users.email은 OAuth 값 그대로 저장되어 대소문자가 섞일 수 있다 — 조회 쪽에서 소문자로 맞춘다.
    // `IgnoreCase` 는 `upper()` 를 내서 `uk_users_email_lower`(V21) 를 못 탄다. 호출자가 소문자를 준다
    @Query("select u from User u where lower(u.email) = :email")
    fun findByEmailLower(email: String): User?
}
