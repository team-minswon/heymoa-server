package com.heymoa.note.domain

import com.heymoa.note.application.exception.NotMeetingStarterException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

private const val PROJECT_ID = "0HZX2K7M9Q4AB"
private const val STARTER_ID = "0HZUSER0001AB"
private const val OTHER_USER_ID = "0HZUSER0002AB"

class NoteTest :
    DescribeSpec({
        describe("Note를 생성하면") {
            it("제목 공백을 제거하고 회의를 시작 전 상태로 만든다") {
                val note = Note.create(PROJECT_ID, " 주간 회의 ")

                note.projectId shouldBe PROJECT_ID
                note.title shouldBe "주간 회의"
                note.meetingStatus shouldBe MeetingStatus.NOT_STARTED
                note.isMeetingActive() shouldBe false
            }

            it("빈 제목과 이백 자 초과 제목을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Note.create(PROJECT_ID, "   ")
                }
                shouldThrow<IllegalArgumentException> {
                    Note.create(PROJECT_ID, "가".repeat(201))
                }
            }

            it("제목의 제어문자를 공백으로 접는다") {
                Note.create(PROJECT_ID, "주간\n회의").title shouldBe "주간 회의"
            }

            it("열세 자리가 아닌 프로젝트 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Note.create("short", "회의")
                }
            }
        }

        describe("Note 제목을 변경하면") {
            it("생성과 같은 정규화를 적용한다") {
                val note = Note.create(PROJECT_ID, "기존")

                note.updateTitle(" 변경 ")

                note.title shouldBe "변경"
            }
        }

        describe("회의를 시작하면") {
            it("최초 호출 유저를 시작자로 기록하고 진행 중 상태가 된다") {
                val note = Note.create(PROJECT_ID, "회의")

                note.startMeetingBy(STARTER_ID)

                note.meetingStartedById shouldBe STARTER_ID
                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
                note.isMeetingActive() shouldBe true
            }

            it("중지 후 다시 시작해도 최초 시작자를 보존한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting()

                note.startMeetingBy(STARTER_ID)

                note.meetingStartedById shouldBe STARTER_ID
                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
            }

            it("시작자가 아닌 유저의 재시작과 종료 시도는 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting()

                shouldThrow<NotMeetingStarterException> { note.startMeetingBy(OTHER_USER_ID) }
                shouldThrow<NotMeetingStarterException> { note.endMeetingBy(OTHER_USER_ID, Instant.now()) }
            }

            it("중지와 재시작을 반복할 수 있다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                repeat(3) {
                    note.pauseMeeting()
                    note.startMeetingBy(STARTER_ID)
                }

                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
                note.meetingStartedById shouldBe STARTER_ID
            }
        }

        describe("회의를 중지하고 종료하면") {
            it("시작자가 IN_PROGRESS에서 ENDED로 전이한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                note.endMeetingBy(STARTER_ID, Instant.now())

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }

            it("IN_PROGRESS에서 PAUSED를 거쳐 ENDED로 전이한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting()

                note.meetingStatus shouldBe MeetingStatus.PAUSED
                note.isMeetingActive() shouldBe false

                note.endMeetingBy(STARTER_ID, Instant.now())

                note.meetingStatus shouldBe MeetingStatus.ENDED
                note.isMeetingActive() shouldBe false
            }

            it("시작 전 회의는 종료할 수 없다") {
                val note = Note.create(PROJECT_ID, "회의")

                shouldThrow<IllegalStateException> { note.endMeetingBy(OTHER_USER_ID, Instant.now()) }
                note.meetingStatus shouldBe MeetingStatus.NOT_STARTED
            }

            it("종료된 회의는 중지 콜백을 흡수하고 재시작과 재종료를 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.endMeetingBy(STARTER_ID, Instant.now())

                note.pauseMeeting()
                shouldThrow<IllegalStateException> { note.startMeetingBy(STARTER_ID) }
                shouldThrow<IllegalStateException> { note.endMeetingBy(STARTER_ID, Instant.now()) }

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }
        }
    })
