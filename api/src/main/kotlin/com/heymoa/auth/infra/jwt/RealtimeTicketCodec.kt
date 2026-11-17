package com.heymoa.auth.infra.jwt

import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.auth.application.RealtimeTicketPort.RealtimeTicket
import com.heymoa.auth.application.RealtimeTicketPort.Verification
import com.heymoa.auth.application.UserAccessRevocationPort
import com.heymoa.shared.infra.AuthProperties
import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.nimbusds.jose.proc.SecurityContext
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidationException
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class RealtimeTicketCodec(
    authProperties: AuthProperties,
    private val revocation: UserAccessRevocationPort,
    private val clock: Clock,
    private val registry: MeterRegistry,
) : RealtimeTicketPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val key = SecretKeySpec(
        Mac.getInstance(HMAC).apply { init(SecretKeySpec(authProperties.accessToken.secret.toByteArray(), HMAC)) }
            .doFinal(KEY_PURPOSE.toByteArray()),
        HMAC,
    )
    private val encoder = NimbusJwtEncoder(ImmutableSecret<SecurityContext>(key))

    // 기본 검사기는 만료에 60초 여유를 둬 수명 30초 티켓보다 길어서 쓰지 않습니다
    private val decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build().apply {
        setJwtValidator(
            OAuth2TokenValidator<Jwt> { jwt ->
                val subject = jwt.subject
                when {
                    AUDIENCE !in jwt.audience.orEmpty() -> failure("audience")
                    jwt.expiresAt?.isAfter(clock.instant()) != true -> failure("expired")
                    subject.isNullOrBlank() -> failure("subject")
                    revocation.isRevoked(subject) -> failure("revoked")
                    else -> OAuth2TokenValidatorResult.success()
                }
            },
        )
    }

    override fun issue(userId: String): RealtimeTicket {
        val now = clock.instant()
        val claims = JwtClaimsSet.builder()
            .subject(userId)
            .audience(listOf(AUDIENCE))
            .issuedAt(now)
            .expiresAt(now.plus(TTL))
            .id(UUID.randomUUID().toString())
            .build()
        val token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
        return RealtimeTicket(token.tokenValue, requireNotNull(token.expiresAt))
    }

    override fun verify(ticket: String): Verification {
        val reason = try {
            return Verification.Valid(requireNotNull(decoder.decode(ticket).subject))
        } catch (e: JwtValidationException) {
            e.errors.first().errorCode
        } catch (_: JwtException) {
            "signature"
        }
        log.warn("실시간 연결 티켓 거절: reason={}", reason)
        registry.counter(REJECTED_METRIC, "reason", reason).increment()
        return Verification.Rejected(reason)
    }

    private fun failure(code: String) = OAuth2TokenValidatorResult.failure(OAuth2Error(code))

    companion object {
        const val AUDIENCE = "ws"
        const val REJECTED_METRIC = "heymoa.realtime.ticket.rejected"
        val TTL: Duration = Duration.ofSeconds(30)
        private const val KEY_PURPOSE = "heymoa-realtime-ticket-v1"
        private const val HMAC = "HmacSHA256"
    }
}
