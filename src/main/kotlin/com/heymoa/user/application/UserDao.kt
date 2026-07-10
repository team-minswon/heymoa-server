package com.heymoa.user.application

import com.heymoa.user.application.dto.UserMeResult

interface UserDao {
    fun findMeById(userId: Long): UserMeResult?
}
