package com.heymoa.auth.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class SignupTicketTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-18T00:00:00Z")

        describe("가입 티켓 생성") {
            it("Google 정보로 10분 동안 사용할 수 있는 티켓을 만든다") {
                val ticket = ticket(now)

                ticket.email shouldBe "user@example.com"
                ticket.tokenVersion shouldBe 1
                ticket.expiresAt shouldBe now.plus(Duration.ofMinutes(10))
                ticket.consumedAt.shouldBeNull()
                ticket.stateAt(now) shouldBe SignupTicketState.USABLE
            }
        }

        describe("가입 티켓 상태") {
            it("만료 시각부터 EXPIRED다") {
                val ticket = ticket(now)

                ticket.stateAt(now.plus(Duration.ofMinutes(10))) shouldBe SignupTicketState.EXPIRED
            }

            it("소비하면 CONSUMED다") {
                val ticket = ticket(now)
                val consumedAt = now.plusSeconds(1)

                ticket.consume(consumedAt)

                ticket.stateAt(consumedAt) shouldBe SignupTicketState.CONSUMED
                ticket.consumedAt shouldBe consumedAt
            }
        }

        describe("가입 티켓 재인증 회전") {
            it("같은 티켓의 프로필과 토큰 및 초대 문맥을 새 값으로 갱신한다") {
                val ticket = ticket(now)
                val rotatedAt = now.plusSeconds(30)

                ticket.rotate(
                    email = " NEW@EXAMPLE.COM ",
                    name = "새 이름",
                    image = "https://example.com/new.png",
                    invitationId = null,
                    newTokenDigest = "b".repeat(64),
                    now = rotatedAt,
                    ttl = Duration.ofMinutes(10),
                )

                ticket.email shouldBe "new@example.com"
                ticket.name shouldBe "새 이름"
                ticket.image shouldBe "https://example.com/new.png"
                ticket.invitationId.shouldBeNull()
                ticket.tokenDigest shouldBe "b".repeat(64)
                ticket.tokenVersion shouldBe 2
                ticket.expiresAt shouldBe rotatedAt.plus(Duration.ofMinutes(10))
                ticket.stateAt(rotatedAt) shouldBe SignupTicketState.USABLE
            }
        }
    }) {
    companion object {
        private fun ticket(now: Instant): SignupTicket = SignupTicket.create(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-sub",
            email = " USER@EXAMPLE.COM ",
            name = "사용자",
            image = null,
            invitationId = "0HZX2K7M9Q4AB",
            tokenDigest = "a".repeat(64),
            now = now,
            ttl = Duration.ofMinutes(10),
        )
    }
}
