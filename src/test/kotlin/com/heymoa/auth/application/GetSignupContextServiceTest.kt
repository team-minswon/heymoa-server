package com.heymoa.auth.application

import com.heymoa.auth.application.dto.SignupContextResult
import com.heymoa.auth.application.exception.ConsumedSignupTicketException
import com.heymoa.auth.application.exception.ExpiredSignupTicketException
import com.heymoa.auth.application.exception.InvalidSignupTicketException
import com.heymoa.auth.application.exception.SignupTicketRequiredException
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class GetSignupContextServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-18T00:00:00Z")
        val repository = mockk<SignupTicketRepository>()
        val tokenHandler = mockk<SignupTicketTokenHandler>()
        val service = GetSignupContextService(repository, tokenHandler, Clock.fixed(now, ZoneOffset.UTC))

        describe("가입 정보 조회") {
            it("쿠키가 없으면 가입 티켓 필요 오류다") {
                shouldThrow<SignupTicketRequiredException> { service(null) }
            }

            it("digest에 해당하는 티켓이 없으면 유효하지 않은 티켓 오류다") {
                every { tokenHandler.digest("unknown") } returns "a".repeat(64)
                every { repository.findByTokenDigest("a".repeat(64)) } returns null

                shouldThrow<InvalidSignupTicketException> { service("unknown") }
            }

            it("만료 티켓은 만료 오류다") {
                val ticket = ticket(now.minus(Duration.ofMinutes(11)))
                every { tokenHandler.digest("raw-token") } returns "a".repeat(64)
                every { repository.findByTokenDigest("a".repeat(64)) } returns ticket

                shouldThrow<ExpiredSignupTicketException> { service("raw-token") }
            }

            it("소비 티켓은 이미 소비된 티켓 오류다") {
                val ticket = ticket(now).also { it.consume(now.minusSeconds(1)) }
                every { tokenHandler.digest("raw-token") } returns "a".repeat(64)
                every { repository.findByTokenDigest("a".repeat(64)) } returns ticket

                shouldThrow<ConsumedSignupTicketException> { service("raw-token") }
            }

            it("사용 가능한 티켓의 가입 화면 정보를 반환한다") {
                val ticket = ticket(now)
                every { tokenHandler.digest("raw-token") } returns "a".repeat(64)
                every { repository.findByTokenDigest("a".repeat(64)) } returns ticket

                service("raw-token") shouldBe SignupContextResult(
                    email = "user@example.com",
                    name = "사용자",
                    image = "https://example.com/profile.png",
                    expiresAt = now.plus(Duration.ofMinutes(10)),
                    invitationId = "0HZX2K7M9Q4AB",
                )
            }
        }
    }) {
    companion object {
        private fun ticket(issuedAt: Instant): SignupTicket = SignupTicket.create(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-sub",
            email = "user@example.com",
            name = "사용자",
            image = "https://example.com/profile.png",
            invitationId = "0HZX2K7M9Q4AB",
            tokenDigest = "a".repeat(64),
            now = issuedAt,
            ttl = Duration.ofMinutes(10),
        )
    }
}
