package com.realillust.auth.application

import com.realillust.auth.application.dto.IssuedAccessToken

interface TokenProvider {
    fun issueAccessToken(userId: String): IssuedAccessToken
}
