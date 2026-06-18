package com.realillust.auth.infra.jwt

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.auth.application.dto.IssuedAccessToken
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class JwtTokenProvider(
    private val jwtEncoder: JwtEncoder,
    private val authProperties: AuthProperties,
) : TokenProvider {

    private val tokenTtl = authProperties.accessToken.ttl

    override fun issueAccessToken(userId: Long): IssuedAccessToken {
        val now = Instant.now()
        val expiresAt = now.plus(tokenTtl)
        
        val claims = JwtClaimsSet.builder()
            .subject(userId.toString())
            .claim(TOKEN_TYPE_CLAIM_NAME, ACCESS_TOKEN_TYPE)
            .issuedAt(now)
            .expiresAt(expiresAt)
            .build()
            
        val jwsHeader = JwsHeader.with(MacAlgorithm.HS256).build()
        val token = jwtEncoder.encode(JwtEncoderParameters.from(jwsHeader, claims)).tokenValue

        return IssuedAccessToken(
            token = token,
            expiresInSeconds = tokenTtl.seconds,
        )
    }

    companion object {
        private const val TOKEN_TYPE_CLAIM_NAME = "token_type"
        private const val ACCESS_TOKEN_TYPE = "access"
    }
}
