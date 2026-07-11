package com.heymoa.user.application

import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetCurrentUserInfoService(private val userDao: UserDao) {

    @Transactional(readOnly = true)
    operator fun invoke(userId: String): CurrentUserInfoProjection = userDao.findCurrentUserInfo(userId)
        ?: throw UserNotFoundException()
}
