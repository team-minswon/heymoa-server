package com.realillust.user.infra.persistence

import com.realillust.user.domain.User
import org.springframework.data.jpa.repository.JpaRepository

interface UserJpaRepository : JpaRepository<User, String>
