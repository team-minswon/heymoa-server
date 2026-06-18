package com.realillust.auth.infra.google

import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeTokenRequest
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.GoogleOAuthClient
import com.realillust.auth.application.dto.GoogleUserInfo
import com.realillust.auth.domain.exception.InvalidGoogleTokenException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class GoogleOAuthClientImpl(
    private val authProperties: AuthProperties,
) : GoogleOAuthClient {

    private val log = LoggerFactory.getLogger(javaClass)

    private val transport = NetHttpTransport()
    private val jsonFactory = GsonFactory.getDefaultInstance()

    private val verifier = GoogleIdTokenVerifier.Builder(transport, jsonFactory)
        .setAudience(listOf(authProperties.google.clientId))
        .build()

    override fun authenticate(code: String): GoogleUserInfo {
        try {
            val tokenResponse = GoogleAuthorizationCodeTokenRequest(
                transport,
                jsonFactory,
                authProperties.google.tokenUri,
                authProperties.google.clientId,
                authProperties.google.clientSecret,
                code,
                authProperties.google.redirectUri
            ).execute()

            val idToken = tokenResponse.idToken ?: throw InvalidGoogleTokenException()
            val googleIdToken = verifier.verify(idToken) ?: throw InvalidGoogleTokenException()
            val payload = googleIdToken.payload
            val email = payload.email
            val emailVerified = payload.emailVerified == true

            if (email != null && !emailVerified) {
                throw InvalidGoogleTokenException()
            }

            return GoogleUserInfo(
                providerAccountId = payload.subject,
                email = email,
                emailVerified = emailVerified,
                name = payload["name"] as? String,
                profileImageUrl = payload["picture"] as? String,
            )
        } catch (e: Exception) {
            log.error("Google authentication failed", e)
            throw InvalidGoogleTokenException()
        }
    }
}
