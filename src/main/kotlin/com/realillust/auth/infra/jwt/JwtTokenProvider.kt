package com.realillust.auth.infra.jwt

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.auth.application.dto.AccessTokenClaims
import com.realillust.auth.application.dto.IssuedAccessToken
import com.realillust.auth.application.exception.BlankTokenException
import com.realillust.auth.application.exception.InvalidTokenException
import com.realillust.auth.application.exception.TokenExpiredException
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.*
import javax.crypto.SecretKey

@Component
class JwtTokenProvider(
    private val authProperties: AuthProperties,
) : TokenProvider {

    private val secretKey: SecretKey = Keys.hmacShaKeyFor(authProperties.accessToken.secret.toByteArray(Charsets.UTF_8))
    private val tokenTtl = authProperties.accessToken.ttl

    override fun issueAccessToken(userId: Long): IssuedAccessToken {
        val now = Instant.now()
        val expiresAt = now.plus(tokenTtl)
        val token = Jwts.builder()
            .subject(userId.toString())
            .claim(TOKEN_TYPE_CLAIM_NAME, ACCESS_TOKEN_TYPE)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiresAt))
            .signWith(secretKey)
            .compact()

        return IssuedAccessToken(
            token = token,
            expiresInSeconds = tokenTtl.seconds,
        )
    }

    override fun parseAccessToken(token: String): AccessTokenClaims {
        if (token.isBlank()) {
            throw BlankTokenException()
        }

        return try {
            val claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .payload

            if (claims[TOKEN_TYPE_CLAIM_NAME] != ACCESS_TOKEN_TYPE) {
                throw InvalidTokenException()
            }

            val userId = claims.subject.toLongOrNull()
                ?: throw InvalidTokenException()

            AccessTokenClaims(userId)
        } catch (e: ExpiredJwtException) {
            throw TokenExpiredException(e)
        } catch (e: JwtException) {
            throw InvalidTokenException(e)
        } catch (e: IllegalArgumentException) {
            throw InvalidTokenException(e)
        }
    }

    companion object {
        private const val TOKEN_TYPE_CLAIM_NAME = "token_type"
        private const val ACCESS_TOKEN_TYPE = "access"
    }
}
