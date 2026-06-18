package com.realillust.user.application

import com.realillust.user.domain.User

interface UserRepository {
    fun save(user: User): User

    fun findById(id: String): User?
}
