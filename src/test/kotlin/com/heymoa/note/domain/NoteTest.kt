package com.heymoa.note.domain

import com.heymoa.note.application.exception.MeetingNotInProgressException
import com.heymoa.note.application.exception.MeetingNotPausedException
import com.heymoa.note.application.exception.NotMeetingStarterException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

private const val PROJECT_ID = "0HZX2K7M9Q4AB"
private const val STARTER_ID = "0HZUSER0001AB"
private const val OTHER_USER_ID = "0HZUSER0002AB"

class NoteTest :
    DescribeSpec({
        describe("Note를 생성하면") {
            it("제목 공백을 제거하고 프로젝트 ID를 보존한다") {
                val note = Note.create(PROJECT_ID, " 주간 회의 ")

                note.projectId shouldBe PROJECT_ID
                note.title shouldBe "주간 회의"
            }

            it("빈 제목과 이백 자 초과 제목을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Note.create(PROJECT_ID, "   ")
                }
                shouldThrow<IllegalArgumentException> {
                    Note.create(PROJECT_ID, "가".repeat(201))
                }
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
            it("최초 호출 유저를 시작자로 기록한다") {
                val note = Note.create(PROJECT_ID, "회의")

                note.startMeetingBy(STARTER_ID)

                note.meetingStartedById shouldBe STARTER_ID
                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
            }

            it("이미 시작자가 있으면 시작자 본인은 재호출을 통과한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                note.startMeetingBy(STARTER_ID)

                note.meetingStartedById shouldBe STARTER_ID
            }

            it("시작자가 아닌 유저의 재시작 시도는 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                shouldThrow<NotMeetingStarterException> { note.startMeetingBy(OTHER_USER_ID) }
            }

            it("PAUSED 상태에서는 시작을 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting(STARTER_ID)

                shouldThrow<MeetingNotInProgressException> { note.startMeetingBy(STARTER_ID) }
            }
        }

        describe("회의를 일시중지하면") {
            it("시작자가 IN_PROGRESS에서 PAUSED로 전이한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                note.pauseMeeting(STARTER_ID)

                note.meetingStatus shouldBe MeetingStatus.PAUSED
            }

            it("시작자가 아니면 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                shouldThrow<NotMeetingStarterException> { note.pauseMeeting(OTHER_USER_ID) }
            }

            it("시작자가 없으면(녹음 전) 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")

                shouldThrow<NotMeetingStarterException> { note.pauseMeeting(STARTER_ID) }
            }

            it("IN_PROGRESS가 아니면 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting(STARTER_ID)

                shouldThrow<MeetingNotInProgressException> { note.pauseMeeting(STARTER_ID) }
            }
        }

        describe("회의를 재개하면") {
            it("시작자가 PAUSED에서 IN_PROGRESS로 전이한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting(STARTER_ID)

                note.resumeMeeting(STARTER_ID)

                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
            }

            it("시작자가 아니면 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting(STARTER_ID)

                shouldThrow<NotMeetingStarterException> { note.resumeMeeting(OTHER_USER_ID) }
            }

            it("PAUSED가 아니면 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                shouldThrow<MeetingNotPausedException> { note.resumeMeeting(STARTER_ID) }
            }
        }

        describe("회의를 종료하면") {
            it("시작자가 IN_PROGRESS에서 ENDED로 전이한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                note.endMeetingBy(STARTER_ID)

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }

            it("PAUSED 상태에서도 시작자가 종료할 수 있다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting(STARTER_ID)

                note.endMeetingBy(STARTER_ID)

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }

            it("시작자가 아닌 유저의 종료는 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                shouldThrow<NotMeetingStarterException> { note.endMeetingBy(OTHER_USER_ID) }
            }

            it("시작자가 없으면(녹음 전) 멤버 누구나 종료할 수 있다") {
                val note = Note.create(PROJECT_ID, "회의")

                note.endMeetingBy(OTHER_USER_ID)

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }

            it("이미 종료된 회의는 도메인이 재전이를 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.endMeetingBy(STARTER_ID)

                shouldThrow<IllegalStateException> { note.endMeetingBy(STARTER_ID) }
            }
        }

        describe("isMeetingActive는") {
            it("시작자가 없으면 false다") {
                val note = Note.create(PROJECT_ID, "회의")

                note.isMeetingActive() shouldBe false
            }

            it("시작자가 있고 IN_PROGRESS면 true다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)

                note.isMeetingActive() shouldBe true
            }

            it("PAUSED면 false다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting(STARTER_ID)

                note.isMeetingActive() shouldBe false
            }
        }
    })
