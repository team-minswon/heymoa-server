package com.heymoa.auth.infra.jwt

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class JwtTokenProvider(
    private val jwtEncoder: JwtEncoder,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) : TokenProvider {
    private val tokenTtl = authProperties.accessToken.ttl

    override fun issueAccessToken(userId: String): String {
        val now = clock.instant()
        val expiresAt = now.plus(tokenTtl)

        val claims = JwtClaimsSet.builder()
            .subject(userId)
            .claim(TOKEN_TYPE_CLAIM_NAME, ACCESS_TOKEN_TYPE)
            .issuedAt(now)
            .expiresAt(expiresAt)
            .build()
        val jwsHeader = JwsHeader.with(MacAlgorithm.HS256).build()

        return jwtEncoder.encode(JwtEncoderParameters.from(jwsHeader, claims)).tokenValue
    }

    companion object {
        private const val TOKEN_TYPE_CLAIM_NAME = "token_type"
        private const val ACCESS_TOKEN_TYPE = "access"
    }
}
