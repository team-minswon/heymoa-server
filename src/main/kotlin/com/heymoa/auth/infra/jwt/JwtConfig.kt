package com.heymoa.auth.infra.jwt

import com.heymoa.common.presentation.api.security.AuthProperties
import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.nimbusds.jose.proc.SecurityContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import javax.crypto.spec.SecretKeySpec

@Configuration
class JwtConfig(private val authProperties: AuthProperties) {
    @Bean
    fun jwtDecoder(): JwtDecoder {
        val secretKey = SecretKeySpec(authProperties.accessToken.secret.toByteArray(), "HmacSHA256")
        return NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build()
    }

    @Bean
    fun jwtEncoder(): JwtEncoder {
        val secretKey = SecretKeySpec(authProperties.accessToken.secret.toByteArray(), "HmacSHA256")
        val immutableSecret = ImmutableSecret<SecurityContext>(secretKey)
        return NimbusJwtEncoder(immutableSecret)
    }
}
