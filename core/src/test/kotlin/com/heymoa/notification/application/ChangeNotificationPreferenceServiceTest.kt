package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationPreferenceNotChangeableException
import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationChannel.WEB
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.notification.domain.NotificationKind.WORKSPACE_INVITATION
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.support.log.LogCapture
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify

private const val USER_ID = "0HZX2K7M9Q4AA"

class ChangeNotificationPreferenceServiceTest :
    DescribeSpec({
        val repository = mockk<NotificationSettingsRepository>()
        val service = ChangeNotificationPreferenceService(repository)

        beforeEach {
            clearMocks(repository)
            justRun { repository.savePreference(any(), any(), any(), any()) }
            every { repository.find(USER_ID) } returns NotificationSettings()
        }

        describe("알림 하나를 바꾸면") {
            it("선택 종류의 제공 채널은 저장하고 무엇을 바꿨는지 남긴다") {
                val lines = LogCapture(ChangeNotificationPreferenceService::class).use {
                    service(USER_ID, MEETING_PAUSED_REMINDER, EMAIL, false)
                    it.lines("알림 설정 변경 완료")
                }

                verify(exactly = 1) { repository.savePreference(USER_ID, MEETING_PAUSED_REMINDER, EMAIL, false) }
                lines shouldBe listOf(
                    "알림 설정 변경 완료: userId=$USER_ID, kind=MEETING_PAUSED_REMINDER, channel=EMAIL, enabled=false",
                )
            }

            it("필수 종류·제공하지 않는 채널·설정을 따르는 종류는 저장하지 않고 거절한다") {
                listOf(
                    WORKSPACE_INVITATION to EMAIL,
                    WORKSPACE_INVITATION to WEB,
                    MEETING_PAUSED_REMINDER to WEB,
                    MEETING_AUTO_ENDED to EMAIL,
                ).forEach { (kind, channel) ->
                    shouldThrow<NotificationPreferenceNotChangeableException> { service(USER_ID, kind, channel, false) }
                }
                verify(exactly = 0) { repository.savePreference(any(), any(), any(), any()) }
            }
        }
    })
