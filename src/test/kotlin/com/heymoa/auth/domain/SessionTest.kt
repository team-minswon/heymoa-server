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

                it("활성 상태이고 직전 토큰 별칭이 없다") {
                    session.userId shouldBe userId
                    session.token shouldBe initialToken
                    session.revokedAt.shouldBeNull()
                    session.previousToken.shouldBeNull()
                }
            }

            context("갱신으로 이어 쓰면") {
                val session = Session(
                    userId = userId,
                    token = initialToken,
                    expiresAt = initialExpiresAt,
                )
                val newExpiresAt = now.plus(2, ChronoUnit.HOURS)

                session.extend(newExpiresAt, "192.168.0.1", "Chrome/100.0")

                it("토큰 값은 그대로이고 만료와 접속 정보만 바뀐다") {
                    session.token shouldBe initialToken
                    session.expiresAt shouldBe newExpiresAt
                    session.ipAddress shouldBe "192.168.0.1"
                    session.userAgent shouldBe "Chrome/100.0"
                }
            }

            context("직전 토큰 별칭을 거두면") {
                val session = Session(
                    userId = userId,
                    token = initialToken,
                    expiresAt = initialExpiresAt,
                    previousToken = "left-over-alias",
                )

                session.forgetPreviousToken()

                it("별칭이 사라지고 현재 토큰은 그대로다") {
                    session.previousToken.shouldBeNull()
                    session.token shouldBe initialToken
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
