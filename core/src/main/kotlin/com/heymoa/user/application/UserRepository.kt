package com.heymoa.user.application

import com.heymoa.user.domain.User

interface UserRepository {
    fun save(user: User): User
    fun findById(id: String): User?
    fun findByEmail(email: String): User?
    fun count(): Long
    fun findAllByIdIn(ids: Collection<String>): List<User>
}
