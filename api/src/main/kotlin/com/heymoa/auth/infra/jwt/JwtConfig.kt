package com.heymoa.auth.infra.jwt

import com.heymoa.auth.application.UserAccessRevocationPort
import com.heymoa.shared.infra.AuthProperties
import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.nimbusds.jose.proc.SecurityContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import javax.crypto.spec.SecretKeySpec

@Configuration
class JwtConfig(private val authProperties: AuthProperties) {
    @Bean
    fun jwtDecoder(revocation: UserAccessRevocationPort): JwtDecoder {
        val secretKey = SecretKeySpec(authProperties.accessToken.secret.toByteArray(), "HmacSHA256")
        return NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build().apply {
            setJwtValidator(
                DelegatingOAuth2TokenValidator(JwtValidators.createDefault(), RevokedUserValidator(revocation)),
            )
        }
    }

    private class RevokedUserValidator(private val revocation: UserAccessRevocationPort) : OAuth2TokenValidator<Jwt> {
        override fun validate(token: Jwt): OAuth2TokenValidatorResult {
            val userId = token.subject?.takeIf { it.isNotBlank() } ?: return OAuth2TokenValidatorResult.success()
            if (!revocation.isRevoked(userId)) return OAuth2TokenValidatorResult.success()
            return OAuth2TokenValidatorResult.failure(
                OAuth2Error(UserAccessRevocationPort.REVOKED_ERROR_CODE, "사용자 접근이 끊겼습니다.", null),
            )
        }
    }

    @Bean
    fun jwtEncoder(): JwtEncoder {
        val secretKey = SecretKeySpec(authProperties.accessToken.secret.toByteArray(), "HmacSHA256")
        val immutableSecret = ImmutableSecret<SecurityContext>(secretKey)
        return NimbusJwtEncoder(immutableSecret)
    }
}
