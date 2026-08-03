package com.heymoa.auth.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.temporal.ChronoUnit

class SessionTest :
    DescribeSpec({
        describe("Session 엔티티는") {
            val now = Instant.now()
            val userId = "user-123"
            val initialToken = "initial-token-value"
            val initialExpiresAt = now.plus(1, ChronoUnit.HOURS)

            context("새로 발급될 때") {
                val session = Session(
                    userId = userId,
                    token = initialToken,
                    expiresAt = initialExpiresAt,
                    ipAddress = "127.0.0.1",
                    userAgent = "Mozilla/5.0",
                )

                it("기본 상태가 활성화 상태여야 한다") {
                    session.userId shouldBe userId
                    session.token shouldBe initialToken
                    // ... 생략
                    session.revokedAt.shouldBeNull()
                }
            }

            context("기존 세션 정보를 갱신하면") {
                val session = Session(
                    userId = userId,
                    token = initialToken,
                    expiresAt = initialExpiresAt,
                )

                val newToken = "rotated-token-value"
                val newExpiresAt = now.plus(2, ChronoUnit.HOURS)
                val newIpAddress = "192.168.0.1"
                val newUserAgent = "Chrome/100.0"

                val previousTokenExpiresAt = now.plusSeconds(60)

                session.rotate(newToken, newExpiresAt, previousTokenExpiresAt, newIpAddress, newUserAgent)

                it("새로운 인증 토큰과 접속 기기 정보로 변경된다") {
                    session.token shouldBe newToken
                    session.expiresAt shouldBe newExpiresAt
                    session.ipAddress shouldBe newIpAddress
                    session.userAgent shouldBe newUserAgent
                }

                it("직전 토큰을 유예 동안 남긴다") {
                    session.previousToken shouldBe initialToken
                    session.acceptsPreviousToken(now) shouldBe true
                    session.acceptsPreviousToken(previousTokenExpiresAt.plusSeconds(1)) shouldBe false
                }
            }

            context("세션을 강제 만료 처리하면") {
                val session = Session(
                    userId = userId,
                    token = initialToken,
                    expiresAt = initialExpiresAt,
                )

                val revokedTime = now.plusSeconds(30)

                session.revoke(revokedTime)

                it("폐기 시간이 기록된다") {
                    session.revokedAt shouldBe revokedTime
                }
            }
        }
    })
