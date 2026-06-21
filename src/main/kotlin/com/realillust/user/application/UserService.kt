package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service

@Service
class UserService(
    private val userRepository: UserRepository,
    private val userDao: UserDao
) {
    fun getMe(userId: String): UserMeResult {
        val user = userRepository.findById(userId)
            ?: throw UserNotFoundException()

        return UserMeResult.from(user)
    }
}
