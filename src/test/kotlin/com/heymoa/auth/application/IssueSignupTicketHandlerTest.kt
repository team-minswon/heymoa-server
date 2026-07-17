package com.heymoa.auth.application

import com.heymoa.auth.application.dto.IssueSignupTicketCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.common.application.IssuedOpaqueToken
import com.heymoa.common.presentation.api.security.AuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class IssueSignupTicketHandlerTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-18T00:00:00Z")
        val repository = mockk<SignupTicketRepository>()
        val tokenHandler = mockk<SignupTicketTokenHandler>()
        val properties = mockk<AuthProperties>()
        val signupProperties = mockk<AuthProperties.SignupTicketProperties>()
        val handler = IssueSignupTicketHandler(
            repository = repository,
            tokenHandler = tokenHandler,
            authProperties = properties,
            clock = Clock.fixed(now, ZoneOffset.UTC),
        )
        val command = IssueSignupTicketCommand(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-sub",
            email = "USER@EXAMPLE.COM",
            name = "사용자",
            image = null,
            invitationId = "0HZX2K7M9Q4AB",
        )

        beforeEach {
            every { properties.signupTicket } returns signupProperties
            every { signupProperties.ttl } returns Duration.ofMinutes(10)
            every { tokenHandler.issue() } returns IssuedOpaqueToken("raw-token", "b".repeat(64))
        }

        describe("가입 티켓 발급") {
            it("기존 티켓이 없으면 새 티켓을 저장한다") {
                val saved = slot<SignupTicket>()
                every {
                    repository.findByProviderAndProviderAccountIdForUpdate(command.provider, command.providerAccountId)
                } returns null
                every { repository.save(capture(saved)) } answers { firstArg() }

                val result = handler(command)

                result.rawToken shouldBe "raw-token"
                saved.captured.email shouldBe "user@example.com"
                saved.captured.invitationId shouldBe "0HZX2K7M9Q4AB"
                saved.captured.tokenVersion shouldBe 1
            }

            it("기존 티켓이 있으면 같은 행을 회전한다") {
                val existing = SignupTicket.create(
                    provider = AccountProvider.GOOGLE,
                    providerAccountId = "google-sub",
                    email = "old@example.com",
                    name = "이전 이름",
                    image = null,
                    invitationId = null,
                    tokenDigest = "a".repeat(64),
                    now = now.minusSeconds(60),
                    ttl = Duration.ofMinutes(10),
                )
                every {
                    repository.findByProviderAndProviderAccountIdForUpdate(command.provider, command.providerAccountId)
                } returns existing
                every { repository.save(existing) } returns existing

                handler(command)

                existing.email shouldBe "user@example.com"
                existing.tokenDigest shouldBe "b".repeat(64)
                existing.tokenVersion shouldBe 2
                verify(exactly = 1) { repository.save(existing) }
            }
        }
    })
