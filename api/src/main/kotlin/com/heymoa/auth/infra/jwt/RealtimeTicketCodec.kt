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

/**
 * 연결 티켓을 만들고 읽는다(APP-1546). 서명 키는 접근 토큰 비밀값에서 [KEY_PURPOSE] 로 HMAC 파생한 별도 키라,
 * 접근 토큰 디코더는 티켓을, 이 디코더는 접근 토큰을 서명 단계에서 거절한다. 새 비밀값을 두지 않는다.
 */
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

    // 기본 검사기(만료 60초 여유)를 쓰지 않는다 — 수명 30초 티켓에 여유가 수명보다 길다. 이유를 지표로 가르려고 코드를 직접 붙인다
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
            // 서명 불일치와 형식 오류를 함께 센다 — 둘 다 「우리 티켓이 아니다」
            "signature"
        }
        // 티켓 원문은 남기지 않는다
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
