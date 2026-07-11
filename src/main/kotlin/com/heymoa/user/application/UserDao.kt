package com.heymoa.user.application

import com.heymoa.user.application.dto.CurrentUserInfoProjection

interface UserDao {

    fun findCurrentUserInfo(userId: String): CurrentUserInfoProjection?
}
