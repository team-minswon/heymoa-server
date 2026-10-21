package com.heymoa.note.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

class BusinessDaysTest :
    DescribeSpec({
        // 2026-10-19 가 월요일이다
        fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(SERVICE_ZONE).toInstant()
        val start = LocalTime.of(9, 0)
        val end = LocalTime.of(19, 0)
        val fallback = LocalTime.of(10, 0)
        fun reminder(pausedAt: String) =
            BusinessDays.intoWindow(BusinessDays.plus(kst(pausedAt), 1), start, end, fallback)
        fun autoEnd(pausedAt: String) = BusinessDays.plus(kst(pausedAt), 3)

        describe("중지 시각에서 리마인더 기한과 자동 종료 기한을 정한다") {
            it("월 14:00 이면 화 14:00, 목 14:00 이다") {
                reminder("2026-10-19T14:00") shouldBe kst("2026-10-20T14:00")
                autoEnd("2026-10-19T14:00") shouldBe kst("2026-10-22T14:00")
            }
            it("목 14:00 이면 금 14:00, 다음 화 14:00 이다") {
                reminder("2026-10-22T14:00") shouldBe kst("2026-10-23T14:00")
                autoEnd("2026-10-22T14:00") shouldBe kst("2026-10-27T14:00")
            }
            it("금 22:30 이면 화 10:00, 수 22:30 이다") {
                reminder("2026-10-23T22:30") shouldBe kst("2026-10-27T10:00")
                autoEnd("2026-10-23T22:30") shouldBe kst("2026-10-28T22:30")
            }
            it("토 11:00 이면 월 11:00, 수 11:00 이다") {
                reminder("2026-10-24T11:00") shouldBe kst("2026-10-26T11:00")
                autoEnd("2026-10-24T11:00") shouldBe kst("2026-10-28T11:00")
            }
        }

        describe("경계") {
            it("일요일의 다음 영업일은 월요일이다") {
                BusinessDays.plus(kst("2026-10-25T23:59"), 1) shouldBe kst("2026-10-26T23:59")
            }
            it("09:00 은 발송 허용 시간 안이다") {
                BusinessDays.intoWindow(kst("2026-10-20T09:00"), start, end, fallback) shouldBe kst("2026-10-20T09:00")
            }
            it("19:00 은 밖이라 다음 영업일 10:00 이다") {
                BusinessDays.intoWindow(kst("2026-10-20T19:00"), start, end, fallback) shouldBe kst("2026-10-21T10:00")
            }
            it("18:59 는 안이다") {
                BusinessDays.intoWindow(kst("2026-10-20T18:59"), start, end, fallback) shouldBe kst("2026-10-20T18:59")
            }
            it("08:59 는 같은 날 10:00 이다") {
                BusinessDays.intoWindow(kst("2026-10-20T08:59"), start, end, fallback) shouldBe kst("2026-10-20T10:00")
            }
            it("금 19:00 은 월 10:00 이다") {
                BusinessDays.intoWindow(kst("2026-10-23T19:00"), start, end, fallback) shouldBe kst("2026-10-26T10:00")
            }
            it("일요일 낮은 월 10:00 이다") {
                BusinessDays.intoWindow(kst("2026-10-25T12:00"), start, end, fallback) shouldBe kst("2026-10-26T10:00")
            }
            it("음수는 앞으로 센다 — 월 14:00 의 3영업일 전은 지난 수 14:00 이다") {
                BusinessDays.plus(kst("2026-10-19T14:00"), -3) shouldBe kst("2026-10-14T14:00")
            }
            it("지난 영업일 수를 센다") {
                BusinessDays.between(kst("2026-10-23T22:30"), kst("2026-10-27T22:29")) shouldBe 1
                BusinessDays.between(kst("2026-10-23T22:30"), kst("2026-10-27T22:30")) shouldBe 2
                BusinessDays.between(kst("2026-10-27T22:30"), kst("2026-10-23T22:30")) shouldBe 0
            }
        }

        describe("하루 상한을 넘은 메일은 다음 영업일 10시로 이월한다") {
            it("평일이면 이튿날, 금·토·일이면 월요일 10시다") {
                BusinessDays.nextBusinessDayAt(kst("2026-10-22T14:00"), fallback) shouldBe kst("2026-10-23T10:00")
                BusinessDays.nextBusinessDayAt(kst("2026-10-23T09:30"), fallback) shouldBe kst("2026-10-26T10:00")
                BusinessDays.nextBusinessDayAt(kst("2026-10-25T23:00"), fallback) shouldBe kst("2026-10-26T10:00")
            }
        }
    })
