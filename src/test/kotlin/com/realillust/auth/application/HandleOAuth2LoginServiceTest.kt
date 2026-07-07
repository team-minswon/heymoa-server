package com.realillust.auth.application

import com.realillust.auth.application.dto.OAuth2LoginCommand
import com.realillust.auth.domain.Account
import com.realillust.organization.application.OrganizationProvisioningHandler
import com.realillust.support.fixture.testAuthProperties
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class HandleOAuth2LoginServiceTest :
    DescribeSpec({
        describe("OAuth 신규 가입") {
            it("기본 조직 생성이 실패하면 세션을 만들지 않는다") {
                val userRepository = mockk<UserRepository>()
                val accountRepository = mockk<AccountRepository>()
                val sessionRepository = mockk<SessionRepository>()
                val tokenProvider = mockk<TokenProvider>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val organizationProvisioningHandler = mockk<OrganizationProvisioningHandler>()
                val service = OAuth2LoginService(
                    userRepository = userRepository,
                    accountRepository = accountRepository,
                    sessionRepository = sessionRepository,
                    tokenProvider = tokenProvider,
                    refreshTokenGenerator = refreshTokenGenerator,
                    authProperties = testAuthProperties(),
                    organizationProvisioningHandler = organizationProvisioningHandler,
                )

                val user = User(
                    name = "Rollback User",
                    email = "rollback-user@example.com",
                    emailVerified = true,
                    image = "https://example.com/google-rollback-user.png",
                )
                every {
                    accountRepository.findByProviderIdAndAccountId("google", "google-rollback-user")
                } returns null
                every { userRepository.save(any()) } returns user
                every { accountRepository.save(any()) } answers { firstArg<Account>() }
                every {
                    organizationProvisioningHandler.createDefaultOrganizationForNewUser(user.id, user.name)
                } throws IllegalStateException("조직 생성 실패")

                val exception = shouldThrow<IllegalStateException> {
                    service(
                        command = OAuth2LoginCommand(
                            providerAccountId = "google-rollback-user",
                            email = "rollback-user@example.com",
                            name = "Rollback User",
                            image = "https://example.com/google-rollback-user.png",
                            emailVerified = true,
                            ipAddress = "127.0.0.1",
                            userAgent = "test",
                        ),
                    )
                }
                exception.message shouldBe "조직 생성 실패"

                verify(exactly = 0) {
                    refreshTokenGenerator.generate()
                    sessionRepository.save(any())
                    tokenProvider.issueAccessToken(any())
                }
            }
        }
    })
