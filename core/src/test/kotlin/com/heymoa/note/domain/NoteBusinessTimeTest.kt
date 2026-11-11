package com.heymoa.note.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NoteBusinessTimeTest :
    DescribeSpec({
        val actual = Instant.parse("2026-11-12T01:00:00.123456Z")
        val business = Instant.parse("2026-11-02T01:00:00.123456Z")
        it("업무 날짜를 지정해도 녹음 시계는 보존하고 종료 후에만 업무 시각을 보여준다") {
            val note = Note.create("0HZX2K7M9Q4AB", "출시 회의")
            note.scheduleBusinessTime(business)
            note.displayStartedAt shouldBe null
            note.startMeetingBy("0HZUSER0001AB")
            note.markMeetingStartedAt(actual)
            note.displayStartedAt shouldBe actual
            note.endMeeting(actual.plusSeconds(504))
            note.meetingStartedAt shouldBe actual
            note.meetingEndedAt shouldBe actual.plusSeconds(504)
            note.displayStartedAt shouldBe business
            note.displayEndedAt shouldBe business.plusSeconds(504)
        }
        it("업무 날짜가 없으면 기존 실제 시각을 유지한다") {
            val note = Note.create("0HZX2K7M9Q4AB", "회의")
            note.startMeetingBy("0HZUSER0001AB")
            note.markMeetingStartedAt(actual)
            note.endMeeting(actual.plusSeconds(10))
            note.displayStartedAt shouldBe actual
            note.displayEndedAt shouldBe actual.plusSeconds(10)
        }
        it("시작과 중지와 종료 이후에는 업무 날짜를 바꿀 수 없다") {
            val note = Note.create("0HZX2K7M9Q4AB", "회의")
            note.scheduleBusinessTime(business)
            note.startMeetingBy("0HZUSER0001AB")
            shouldThrow<IllegalStateException> { note.scheduleBusinessTime(actual) }
            note.markMeetingStartedAt(actual)
            note.pauseMeeting()
            shouldThrow<IllegalStateException> { note.scheduleBusinessTime(actual) }
            note.endMeeting(actual.plusSeconds(10))
            shouldThrow<IllegalStateException> { note.scheduleBusinessTime(actual) }
            note.businessStartedAt shouldBe business
        }
        it("KST 자정을 지나는 업무 회의도 실제 경과 시간을 유지한다") {
            val note = Note.create("0HZX2K7M9Q4AB", "회의")
            val nearMidnight = Instant.parse("2026-11-02T14:59:50Z")
            note.scheduleBusinessTime(nearMidnight)
            note.startMeetingBy("0HZUSER0001AB")
            note.markMeetingStartedAt(actual)
            note.endMeeting(actual.plusSeconds(30))
            note.displayEndedAt shouldBe Instant.parse("2026-11-02T15:00:20Z")
        }
    })
