package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service

@Service
class GetCurrentUserService(private val userDao: UserDao) {
    operator fun invoke(userId: Long): UserMeResult =
        userDao.findMeById(userId) ?: throw UserNotFoundException("내 정보 조회 대상 사용자를 찾을 수 없습니다. userId=$userId")
}
