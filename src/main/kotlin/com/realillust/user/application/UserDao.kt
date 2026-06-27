package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult

interface UserDao {
    fun findMeById(userId: Long): UserMeResult?
}
