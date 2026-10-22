package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.support.log.LogCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val INVITATION_ID = "0HZX2K7M9Q4AK"
private const val WORKSPACE_ID = "0HZX2K7M9Q4AW"
private const val NOTIFICATION_ID = "0HZX2K7M9Q4AN"

class NotificationDispatcherTest :
    DescribeSpec({
        val repository = mockk<NotificationRepository>()
        val settings = mockk<NotificationSettingsHandler>()
        val productEvents = mockk<ProductEvents>()
        val dispatcher = NotificationDispatcher(repository, settings, productEvents, mockk(relaxed = true))
        val request = NotificationRequested(
            kind = NotificationKind.WORKSPACE_INVITATION.name,
            recipientUserId = USER_ID,
            resourceId = INVITATION_ID,
            payload = mapOf("workspaceId" to WORKSPACE_ID, "workspaceName" to "제품팀"),
            workspaceId = WORKSPACE_ID,
        )

        beforeTest {
            clearMocks(repository, settings, productEvents)
            justRun { productEvents.record(any()) }
        }

        it("웹으로 받으면 키를 붙여 행을 하나 넣고 종류만 실은 사건을 남긴다") {
            every { settings.receives(USER_ID, NotificationKind.WORKSPACE_INVITATION, NotificationChannel.WEB) } returns
                true
            val inserted = slot<Notification>()
            every { repository.insertIfAbsent(capture(inserted)) } returns NOTIFICATION_ID
            val event = slot<ProductEvent>()
            justRun { productEvents.record(capture(event)) }

            val lines = LogCapture(NotificationDispatcher::class).use {
                dispatcher.on(request)
                it.lines("알림 생성 완료")
            }

            // 같은 사용자·종류의 알림이 여럿이어도 어느 행인지 가린다. 수신자는 대상 키로 남긴다
            lines.single() shouldContain "notificationId=$NOTIFICATION_ID"
            lines.single() shouldContain "targetUserId=$USER_ID"

            inserted.captured.dedupeKey shouldBe "WORKSPACE_INVITATION:$INVITATION_ID"
            inserted.captured.payload shouldBe request.payload
            event.captured.name shouldBe ProductEventName.NOTIFICATION_CREATED
            event.captured.properties shouldBe mapOf("type" to "workspace_invitation")
            event.captured.workspaceId shouldBe WORKSPACE_ID
        }

        it("같은 키의 행이 이미 있으면 사건을 남기지 않는다") {
            every { settings.receives(any(), any(), any()) } returns true
            every { repository.insertIfAbsent(any()) } returns null

            dispatcher.on(request)

            verify(exactly = 0) { productEvents.record(any()) }
        }

        it("웹으로 받지 않으면 행을 만들지 않는다") {
            every { settings.receives(any(), any(), any()) } returns false

            dispatcher.on(request)

            verify(exactly = 0) { repository.insertIfAbsent(any()) }
            verify(exactly = 0) { productEvents.record(any()) }
        }

        it("웹 채널이 없는 종류는 설정도 행도 보지 않는다") {
            dispatcher.on(request.copy(kind = NotificationKind.MEETING_PAUSED_REMINDER.name))

            verify(exactly = 0) { settings.receives(any(), any(), any()) }
            verify(exactly = 0) { repository.insertIfAbsent(any()) }
        }
    })
