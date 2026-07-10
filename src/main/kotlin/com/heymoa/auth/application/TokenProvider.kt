package com.heymoa.auth.application

import com.heymoa.auth.application.dto.IssuedAccessToken

interface TokenProvider {
    fun issueAccessToken(userId: Long): IssuedAccessToken
}
