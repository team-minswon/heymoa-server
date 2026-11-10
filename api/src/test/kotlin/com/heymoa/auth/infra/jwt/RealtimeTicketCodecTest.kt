package com.heymoa.auth.infra.jwt

import com.heymoa.auth.application.RealtimeTicketPort.Verification
import com.heymoa.auth.application.UserAccessRevocationPort
import com.heymoa.shared.infra.AuthProperties
import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.nimbusds.jose.proc.SecurityContext
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class RealtimeTicketCodecTest :
    DescribeSpec({
        val secret = "test-access-token-secret-at-least-32-bytes!!"
        val now = Instant.parse("2026-11-10T00:00:00Z")
        val authProperties = mockk<AuthProperties>()
        val accessProperties = mockk<AuthProperties.AccessTokenProperties>()
        every { authProperties.accessToken } returns accessProperties
        every { accessProperties.secret } returns secret
        every { accessProperties.ttl } returns java.time.Duration.ofMinutes(15)
        val revocation = mockk<UserAccessRevocationPort>()
        every { revocation.isRevoked(any()) } returns false

        val registry = SimpleMeterRegistry()
        fun codec(at: Instant = now) =
            RealtimeTicketCodec(authProperties, revocation, Clock.fixed(at, ZoneOffset.UTC), registry)
        fun rejected(reason: String) = registry.counter(RealtimeTicketCodec.REJECTED_METRIC, "reason", reason).count()
        val jwtConfig = JwtConfig(authProperties)
        val accessDecoder = jwtConfig.jwtDecoder(revocation)

        // 파생 키를 시험 안에서 다시 계산해 aud 만 다른 티켓을 만든다
        fun ticketWithAudience(aud: String): String {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
            val key = SecretKeySpec(mac.doFinal("heymoa-realtime-ticket-v1".toByteArray()), "HmacSHA256")
            val claims = JwtClaimsSet.builder().subject("u1").audience(listOf(aud))
                .issuedAt(now).expiresAt(now.plusSeconds(30)).build()
            return NimbusJwtEncoder(ImmutableSecret<SecurityContext>(key))
                .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue
        }

        describe("연결 티켓") {
            it("발급한 티켓은 수명 안에서 통과하고 만료 시각은 발급+30초다") {
                val ticket = codec().issue("u1")
                ticket.expiresAt shouldBe now.plusSeconds(30)
                codec(now.plusSeconds(29)).verify(ticket.value) shouldBe Verification.Valid("u1")
            }
            it("수명이 지나면 expired 로 거절한다") {
                val ticket = codec().issue("u1")
                codec(now.plusSeconds(30)).verify(ticket.value) shouldBe Verification.Rejected("expired")
                rejected("expired") shouldBe 1.0
            }
            it("변조하면 signature 로 거절한다") {
                val value = codec().issue("u1").value
                val tampered = value.dropLast(2) + if (value.endsWith("AA")) "BB" else "AA"
                codec().verify(tampered) shouldBe Verification.Rejected("signature")
                codec().verify("") shouldBe Verification.Rejected("signature")
            }
            it("다른 aud 는 audience 로 거절한다") {
                codec().verify(ticketWithAudience("api")) shouldBe Verification.Rejected("audience")
            }
            it("탈퇴한 사용자는 revoked 로 거절한다") {
                every { revocation.isRevoked("gone") } returns true
                codec().verify(codec().issue("gone").value) shouldBe Verification.Rejected("revoked")
            }
        }

        describe("접근 토큰과 키가 갈린다") {
            it("접근 토큰을 티켓 자리에 넣으면 signature 로 거절한다") {
                val accessToken = JwtTokenProvider(jwtConfig.jwtEncoder(), authProperties, Clock.systemUTC())
                    .issueAccessToken("u1")
                accessDecoder.decode(accessToken).subject shouldBe "u1"
                codec(Instant.now()).verify(accessToken) shouldBe Verification.Rejected("signature")
            }
            it("접근 토큰 디코더는 티켓을 거절한다") {
                val ticket = codec(Instant.now()).issue("u1")
                shouldThrow<JwtException> { accessDecoder.decode(ticket.value) }
            }
        }
    })
