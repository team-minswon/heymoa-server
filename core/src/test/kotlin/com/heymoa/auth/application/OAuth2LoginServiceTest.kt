package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.Session
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.log.LogCapture
import com.heymoa.user.application.UserMetrics
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Duration

class OAuth2LoginServiceTest :
    DescribeSpec({
        val command = OAuth2LoginCommand(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-account-id",
            email = "hong@example.com",
            name = "홍길동",
            image = null,
            ipAddress = "127.0.0.1",
            userAgent = "test-agent",
        )

        describe("OAuth2 로그인을 처리할 때") {
            val userRepository = mockk<UserRepository>()
            val accountRepository = mockk<AccountRepository>()
            val sessionRepository = mockk<SessionRepository>()
            val authProperties = mockk<AuthProperties>()
            val tokenProvider = mockk<TokenProvider>()
            val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
            val provisionGoogleUserHandler = mockk<ProvisionGoogleUserHandler>()
            val productEvents = mockk<ProductEvents>(relaxed = true)
            val refreshTokenProperties = mockk<AuthProperties.RefreshTokenProperties>()
            val savedSession = mockk<Session> { every { id } returns "01SESSION0001" }
            val service = OAuth2LoginService(
                ResolveOAuthUserHandler(
                    userRepository,
                    accountRepository,
                    provisionGoogleUserHandler,
                    UserMetrics(mockk(relaxed = true)),
                    productEvents,
                ),
                IssueSessionHandler(
                    sessionRepository,
                    tokenProvider,
                    refreshTokenGenerator,
                    authProperties,
                    Clock.systemUTC(),
                    userRepository,
                    mockk(relaxed = true),
                ),
            )

            beforeEach {
                clearMocks(
                    provisionGoogleUserHandler,
                    accountRepository,
                    sessionRepository,
                    productEvents,
                    answers = false,
                    recordedCalls = true,
                )
                every { authProperties.refreshToken } returns refreshTokenProperties
                every { refreshTokenProperties.ttl } returns Duration.ofDays(14)
                every { tokenProvider.issueAccessToken(any()) } returns "access-token"
                every { refreshTokenGenerator.generate() } returns "refresh-token"
                every { userRepository.isActive(any()) } returns true
                every { refreshTokenGenerator.hash("refresh-token") } returns "hashed-refresh-token"
                every { sessionRepository.save(any()) } returns savedSession
            }

            context("연결된 계정이 없으면") {
                val newUser = mockk<User> {
                    every { id } returns "01USER0000001"
                    every { name } returns "홍길동"
                }

                beforeEach {
                    every {
                        accountRepository.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
                    } returns null
                    every { provisionGoogleUserHandler(command) } returns newUser
                    every { accountRepository.save(any()) } answers { firstArg() }
                }

                // web 은 신규인지 모른다 — 가입은 서버만 센다(APP-1071)
                it("가입 사건을 새 사용자 ID 로 한 번 남긴다") {
                    service(command)

                    verify(exactly = 1) {
                        productEvents.record(
                            match {
                                it.name == ProductEventName.USER_SIGNED_UP &&
                                    it.userId == "01USER0000001" &&
                                    it.properties == mapOf("provider" to "google")
                            },
                        )
                    }
                }

                it("가입이 커밋되면 이름과 함께 로그 한 줄을 남기고 이메일은 싣지 않는다") {
                    LogCapture(ResolveOAuthUserHandler::class).use { capture ->
                        service(command)

                        capture.lines("신규 가입 완료") shouldBe
                            listOf("신규 가입 완료: userId=01USER0000001, userName=홍길동, provider=google")
                    }
                }

                it("결과에 신규 가입 표시를 싣는다") {
                    service(command).newUser shouldBe true
                }

                it("신규 사용자를 구성하고 계정을 한 번 저장한다") {
                    service(command)

                    verify(exactly = 1) { provisionGoogleUserHandler(command) }
                    verify(exactly = 1) {
                        accountRepository.save(
                            match {
                                it.userId == "01USER0000001" &&
                                    it.provider == AccountProvider.GOOGLE &&
                                    it.accountId == command.providerAccountId
                            },
                        )
                    }
                }
            }

            context("연결된 계정이 있으면") {
                val account = mockk<Account> { every { userId } returns "01USER0000001" }
                val existingUser = mockk<User> { every { id } returns "01USER0000001" }

                beforeEach {
                    every {
                        accountRepository.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
                    } returns account
                    every { userRepository.findById("01USER0000001") } returns existingUser
                }

                it("재로그인에는 가입 로그를 남기지 않는다") {
                    LogCapture(ResolveOAuthUserHandler::class).use { capture ->
                        service(command)

                        capture.lines("신규 가입 완료") shouldBe emptyList()
                    }
                }

                it("결과에 신규 가입 표시를 싣지 않는다") {
                    service(command).newUser shouldBe false
                }

                it("신규 사용자 구성과 계정 저장을 생략한다") {
                    service(command)

                    verify(exactly = 0) { productEvents.record(any()) }

                    verify(exactly = 0) { provisionGoogleUserHandler(any()) }
                    verify(exactly = 0) { accountRepository.save(any()) }
                }

                it("기존 사용자의 새 세션은 저장한다") {
                    service(command)

                    verify(exactly = 1) {
                        sessionRepository.save(match { it.userId == "01USER0000001" })
                    }
                    verify(exactly = 0) { provisionGoogleUserHandler(any()) }
                    verify(exactly = 0) { accountRepository.save(any()) }
                }
            }
        }
    })
