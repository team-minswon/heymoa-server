package com.heymoa.notification.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NotificationTest :
    DescribeSpec({
        describe("알림을 읽음 처리하면") {
            it("읽지 않은 알림에 읽은 시각을 기록한다") {
                val notification = Notification.workspaceInvitation("0HZXEC1MK6P2P", "0HZXEC1MK6P2Q")
                val now = Instant.parse("2026-07-21T00:00:00Z")
                notification.markRead(now)
                notification.readAt shouldBe now
            }
            it("이미 읽은 알림의 read_at은 덮어쓰지 않는다") {
                val notification = Notification.workspaceInvitation("0HZXEC1MK6P2P", "0HZXEC1MK6P2Q")
                val first = Instant.parse("2026-07-21T00:00:00Z")
                notification.markRead(first)
                notification.markRead(first.plusSeconds(60))
                notification.readAt shouldBe first
            }
        }
    })
