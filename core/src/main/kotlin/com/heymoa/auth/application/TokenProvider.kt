package com.heymoa.auth.application

interface TokenProvider {
    fun issueAccessToken(userId: String): String
}
