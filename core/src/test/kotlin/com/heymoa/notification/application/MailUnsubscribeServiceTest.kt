package com.heymoa.notification.application

import com.heymoa.notification.application.dto.UnsubscribeToken
import com.heymoa.notification.application.dto.UnsubscribeVia
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.notification.application.exception.MailUnsubscribeRateLimitedException
import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.MeetingAutoEndSwitch
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEventPort
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.domain.Language
import com.heymoa.shared.infra.MailUnsubscribeProperties
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val TOKEN = "1.payload.sig"

class MailUnsubscribeServiceTest :
    DescribeSpec({
        val tokenPort = mockk<UnsubscribeTokenPort>()
        val settingsRepository = mockk<NotificationSettingsRepository>()
        val userRepository = mockk<UserRepository>()
        val rateLimit = mockk<MailUnsubscribeRateLimitPort>()
        val eventPort = mockk<ProductEventPort>(relaxed = true)
        val autoEnd = mockk<MeetingAutoEndSwitch>()
        val handler = MailUnsubscribeHandler(
            tokenPort,
            settingsRepository,
            userRepository,
            rateLimit,
            WebProperties("https://heymoa.app"),
            MailUnsubscribeProperties(apiBaseUrl = "https://api.heymoa.app"),
            autoEnd,
        )
        val get = GetMailUnsubscribeService(handler)
        val unsubscribe =
            UnsubscribeMailService(handler, settingsRepository, ProductEvents(eventPort, TestTraffic(emptySet())))
        var settings = NotificationSettings()
        val now = Instant.parse("2026-10-22T00:00:00Z")

        beforeEach {
            clearMocks(tokenPort, settingsRepository, userRepository, rateLimit, eventPort)
            settings = NotificationSettings()
            every { tokenPort.read(TOKEN) } returns UnsubscribeToken(USER_ID, MEETING_AUTO_ENDED, 0)
            every { autoEnd.isActive() } returns false
            every { rateLimit.tryAcquire(USER_ID, any(), any()) } returns true
            every { settingsRepository.find(USER_ID) } answers { settings }
            every { userRepository.findById(USER_ID) } returns
                User.restore(USER_ID, "앨리스", "alice@example.com", null, now, now)
            justRun { settingsRepository.savePreference(any(), any(), any(), any()) }
        }

        describe("링크를 열면(GET)") {
            it("가린 이메일과 꺼질 설정 항목을 돌려주고 아무것도 바꾸지 않는다") {
                val result = get(TOKEN)

                result.kind shouldBe MEETING_PAUSED_REMINDER
                result.maskedEmail shouldBe "al***@example.com"
                result.unsubscribed shouldBe false
                verify(exactly = 0) { settingsRepository.savePreference(any(), any(), any(), any()) }
                verify(exactly = 0) { eventPort.capture(any()) }
            }

            it("자동 종료가 실제로 돌고 있는지를 함께 돌려준다") {
                get(TOKEN).autoEndActive shouldBe false
                every { autoEnd.isActive() } returns true
                get(TOKEN).autoEndActive shouldBe true
            }
        }

        describe("끄면(POST)") {
            it("자동 종료 안내 링크여도 리마인더 항목을 끄고, 이메일 없는 사건을 한 번 보낸다") {
                val event = slot<ProductEvent>()
                every { eventPort.capture(capture(event)) } answers { }

                unsubscribe(TOKEN, UnsubscribeVia.ONE_CLICK).unsubscribed shouldBe true

                verify(exactly = 1) {
                    settingsRepository.savePreference(USER_ID, MEETING_PAUSED_REMINDER, EMAIL, false)
                }
                event.captured.name shouldBe ProductEventName.EMAIL_UNSUBSCRIBED
                event.captured.userId shouldBe USER_ID
                event.captured.properties shouldBe mapOf("kind" to "meeting_auto_ended", "via" to "one_click")
            }

            it("이미 꺼져 있으면 쓰지도 사건을 보내지도 않고 같은 결과다(멱등)") {
                settings = NotificationSettings(choices = mapOf((MEETING_PAUSED_REMINDER to EMAIL) to false))

                unsubscribe(TOKEN, UnsubscribeVia.LINK).unsubscribed shouldBe true
                get(TOKEN).unsubscribed shouldBe true

                verify(exactly = 0) { settingsRepository.savePreference(any(), any(), any(), any()) }
                verify(exactly = 0) { eventPort.capture(any()) }
            }
        }

        describe("거절") {
            it("사용자별 무효화 번호가 올라갔으면 그 사용자의 이전 링크는 죽는다") {
                settings = NotificationSettings(unsubscribeTokenVersion = 1)

                shouldThrow<InvalidUnsubscribeTokenException> { unsubscribe(TOKEN, UnsubscribeVia.LINK) }
                    .reason shouldBe InvalidUnsubscribeTokenException.Reason.REVOKED
                verify(exactly = 0) { settingsRepository.savePreference(any(), any(), any(), any()) }
            }

            it("사용자가 없으면 무효화와 같이 거절한다") {
                every { userRepository.findById(USER_ID) } returns null

                shouldThrow<InvalidUnsubscribeTokenException> { get(TOKEN) }
                    .reason shouldBe InvalidUnsubscribeTokenException.Reason.REVOKED
            }

            it("횟수를 넘으면 설정을 읽기 전에 거절한다") {
                every { rateLimit.tryAcquire(USER_ID, any(), any()) } returns false

                shouldThrow<MailUnsubscribeRateLimitedException> { unsubscribe(TOKEN, UnsubscribeVia.LINK) }
                verify(exactly = 0) { settingsRepository.find(any()) }
            }
        }

        describe("링크를 만들면") {
            it("지금 무효화 번호로 서명하고, 사람용은 메일 언어를 실은 web 확인 화면·원클릭은 server 주소다") {
                settings = NotificationSettings(unsubscribeTokenVersion = 3)
                every { tokenPort.issue(USER_ID, MEETING_PAUSED_REMINDER, 3) } returns "1.p.s"

                val links = handler.links(USER_ID, MEETING_PAUSED_REMINDER, Language.EN)

                links.pageUrl shouldBe "https://heymoa.app/unsubscribe?t=1.p.s&lang=en"
                links.oneClickUrl shouldBe "https://api.heymoa.app/v1/mail/unsubscribe?t=1.p.s"
                links.headers.toList() shouldBe listOf(
                    "List-Unsubscribe" to "<https://api.heymoa.app/v1/mail/unsubscribe?t=1.p.s>",
                    "List-Unsubscribe-Post" to "List-Unsubscribe=One-Click",
                )
            }
        }

        describe("이메일 가리기") {
            it("로컬 부분의 앞 두 글자만 남긴다") {
                MailUnsubscribeHandler.mask("alice@example.com") shouldBe "al***@example.com"
                MailUnsubscribeHandler.mask("ab@example.com") shouldBe "a***@example.com"
                MailUnsubscribeHandler.mask("broken") shouldBe "***"
            }
        }
    })
