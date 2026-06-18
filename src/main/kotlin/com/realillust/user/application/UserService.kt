package com.realillust.user.application

import org.springframework.stereotype.Service

@Service
class UserService(
    private val userRepository: UserRepository,
    private val userDao: UserDao
) {
}
