package com.heymoa.onboardingmail.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

class OnboardingMailTimingTest :
    DescribeSpec({
        // 2026-11-09 가 월요일이다
        fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(SERVICE_ZONE).toInstant()
        val delay = Duration.ofHours(6)
        val time = LocalTime.of(8, 30)
        fun sendAt(signedUp: String) = OnboardingMailTiming.sendAt(kst(signedUp), delay, time)

        describe("가입 후 6시간 이상 지난 다음 평일 08:30 에 보낸다") {
            it("월 02:00 에 가입하면 그날 아침 08:30 이다") {
                sendAt("2026-11-09T02:00") shouldBe kst("2026-11-09T08:30")
            }
            it("월 02:30 은 정확히 6시간 뒤가 08:30 이라 그날 아침이다") {
                sendAt("2026-11-09T02:30") shouldBe kst("2026-11-09T08:30")
            }
            it("월 05:00 은 6시간이 안 지나 화 08:30 이다") {
                sendAt("2026-11-09T05:00") shouldBe kst("2026-11-10T08:30")
            }
            it("월 08:29 도 화 08:30 이다 — 1분 뒤에 가지 않는다") {
                sendAt("2026-11-09T08:29") shouldBe kst("2026-11-10T08:30")
            }
            it("월 14:00 은 화 08:30 이다") {
                sendAt("2026-11-09T14:00") shouldBe kst("2026-11-10T08:30")
            }
            it("금 14:00 은 월 08:30 이다") {
                sendAt("2026-11-13T14:00") shouldBe kst("2026-11-16T08:30")
            }
            it("토·일 가입은 월 08:30 이다") {
                sendAt("2026-11-14T03:00") shouldBe kst("2026-11-16T08:30")
                sendAt("2026-11-15T20:00") shouldBe kst("2026-11-16T08:30")
            }
            it("금 02:00 은 그날 08:30 이고 월 02:00 도 그날이다") {
                sendAt("2026-11-13T02:00") shouldBe kst("2026-11-13T08:30")
            }
        }

        describe("실제 가입자의 가입 시각으로 보면") {
            it("11/09 11:07 KST 가입(이지훈)은 11/10 08:30 이다") {
                sendAt("2026-11-09T11:07") shouldBe kst("2026-11-10T08:30")
            }
        }

        describe("발송 창은 평일 08:30 부터 3시간이다") {
            val window = Duration.ofHours(3)
            fun inWindow(at: String) = OnboardingMailTiming.inWindow(kst(at), time, window)
            it("08:30 은 안, 08:29 와 11:30 은 밖이다") {
                inWindow("2026-11-09T08:30") shouldBe true
                inWindow("2026-11-09T11:29") shouldBe true
                inWindow("2026-11-09T08:29") shouldBe false
                inWindow("2026-11-09T11:30") shouldBe false
            }
            it("토요일 08:30 은 밖이다") {
                inWindow("2026-11-14T08:30") shouldBe false
            }
        }
    })
