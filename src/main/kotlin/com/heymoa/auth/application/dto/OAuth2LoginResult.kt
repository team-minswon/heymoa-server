package com.heymoa.auth.application.dto

sealed interface OAuth2LoginResult {
    data class Authenticated(val accessToken: String, val refreshToken: String, val returnTo: String) :
        OAuth2LoginResult

    data class SignupRequired(val signupTicket: String, val redirectPath: String = "/signup/confirm") :
        OAuth2LoginResult
}
