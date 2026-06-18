package com.realillust.auth.application

import com.realillust.auth.application.dto.GoogleUserInfo

interface GoogleOAuthClient {
    fun authenticate(code: String): GoogleUserInfo
}
