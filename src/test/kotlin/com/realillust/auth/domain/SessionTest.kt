package com.realillust.auth.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class SessionTest :
    DescribeSpec({
        describe("세션 회전") {
            it("리프레시 토큰과 만료 시각 및 요청 메타데이터를 교체한다") {
                val session = Session(
                    userId = 1L,
                    token = "old-token",
                    expiresAt = Instant.parse("2026-01-01T00:00:00Z"),
                    ipAddress = "old-ip",
                    userAgent = "old-agent",
                )
                val nextExpiresAt = Instant.parse("2026-02-01T00:00:00Z")

                session.rotate(
                    token = "next-token",
                    expiresAt = nextExpiresAt,
                    ipAddress = "203.0.113.10",
                    userAgent = "new-agent",
                )

                session.token shouldBe "next-token"
                session.expiresAt shouldBe nextExpiresAt
                session.ipAddress shouldBe "203.0.113.10"
                session.userAgent shouldBe "new-agent"
            }
        }

        describe("세션 폐기") {
            it("폐기 시각을 기록한다") {
                val session = Session(
                    userId = 1L,
                    token = "token",
                    expiresAt = Instant.parse("2026-01-01T00:00:00Z"),
                )
                val revokedAt = Instant.parse("2025-12-01T00:00:00Z")

                session.revoke(revokedAt)

                session.revokedAt shouldBe revokedAt
            }
        }
    })
