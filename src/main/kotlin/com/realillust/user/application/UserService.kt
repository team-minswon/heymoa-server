package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service

@Service
class UserService(private val userDao: UserDao) {
    fun getMe(userId: Long): UserMeResult =
        userDao.findMeById(userId) ?: throw UserNotFoundException()
}
