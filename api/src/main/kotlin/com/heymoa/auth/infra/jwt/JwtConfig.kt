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
    /**
     * 접근 토큰을 읽는 곳은 모두 이 디코더를 쓴다 — 쿠키 체인의 resource server, 외부 에이전트 인가의 쿠키 필터, 세션 조회.
     * 그래서 탈퇴한 사용자의 토큰 거절(PRO-69, APP-1378)을 여기 한 곳에 건다. WebSocket 도 핸드셰이크가 쿠키 체인을 지난다.
     */
    @Bean
    fun jwtDecoder(revocation: UserAccessRevocationPort): JwtDecoder {
        val secretKey = SecretKeySpec(authProperties.accessToken.secret.toByteArray(), "HmacSHA256")
        return NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build().apply {
            setJwtValidator(
                DelegatingOAuth2TokenValidator(JwtValidators.createDefault(), RevokedUserValidator(revocation)),
            )
        }
    }

    /** 탈퇴한(또는 없는) 사용자의 토큰은 서명·만료가 맞아도 거절한다. 실패는 resource server 가 401 로 옮긴다. */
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
