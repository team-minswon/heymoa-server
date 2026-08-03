package com.heymoa.user.infra.persistence

import com.heymoa.user.domain.User
import org.springframework.data.jpa.repository.JpaRepository

interface UserJpaRepository : JpaRepository<User, String> {
    // users.email은 OAuth 값 그대로 저장되어 대소문자가 섞일 수 있다 — 조회 쪽에서 무시한다
    fun findByEmailIgnoreCase(email: String): User?
}
