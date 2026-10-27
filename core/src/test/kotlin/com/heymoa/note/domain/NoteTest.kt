package com.heymoa.note.domain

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
        }

        describe("회의 맥락을 바꾸면") {
            it("주제는 한 줄로 접고 배경은 양끝 공백만 지우며 빈 값은 비운다") {
                val note = Note.create(PROJECT_ID, "회의")

                note.updateContext(" 분기\n로드맵 ", "  첫 줄\n둘째 줄\n ")
                note.contextTopic shouldBe "분기 로드맵"
                note.contextBackground shouldBe "첫 줄\n둘째 줄"

                note.updateContext("  ", null)
                note.contextTopic shouldBe null
                note.contextBackground shouldBe null
            }

            it("NUL 문자는 지운다 — 저장소가 받지 못한다") {
                val note = Note.create(PROJECT_ID, "회의")

                note.updateContext("주\u0000제", "앞\u0000뒤")
                note.contextTopic shouldBe "주 제"
                note.contextBackground shouldBe "앞뒤"
            }

            it("처음에는 비어 있고 상한(200/1,000자)을 넘기면 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.contextTopic shouldBe null

                note.updateContext("가".repeat(200), "가".repeat(1_000))
                shouldThrow<IllegalArgumentException> { note.updateContext("가".repeat(201), null) }
                shouldThrow<IllegalArgumentException> { note.updateContext(null, "가".repeat(1_001)) }
            }
        }

        describe("Note 제목을 변경하면") {
            it("생성과 같은 정규화를 적용한다") {
                val note = Note.create(PROJECT_ID, "기존")

                note.updateTitle(" 변경 ")

                note.title shouldBe "변경"
            }
        }

        describe("회의 언어") {
            it("최초 시작 때 고정하고 다른 언어로 재개해도 바뀌지 않습니다") {
                for (initial in listOf(com.heymoa.shared.domain.Language.EN, null)) {
                    val note = Note.create(PROJECT_ID, "회의")
                    note.startMeetingBy(STARTER_ID, initial)
                    note.language shouldBe initial
                    note.pauseMeeting()
                    note.startMeetingBy(OTHER_USER_ID, com.heymoa.shared.domain.Language.KO)
                    note.language shouldBe initial
                }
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

            // 시작은 누구나 되는데 재개만 시작자만인 비대칭에 근거가 없었다. 시작자는 이제
            // 기록으로만 남고, 그 값은 남이 재개해도 안 바뀐다 — 처음 시작한 사람이 누구였는지는
            // 여전히 사실이기 때문이다.
            it("시작자가 아닌 유저도 재개하고 종료하며 시작자 기록은 안 바뀐다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting()

                note.startMeetingBy(OTHER_USER_ID)
                note.meetingStartedById shouldBe STARTER_ID
                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS

                note.endMeeting(Instant.now())
                note.meetingStatus shouldBe MeetingStatus.ENDED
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

                note.endMeeting(Instant.now())

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }

            it("IN_PROGRESS에서 PAUSED를 거쳐 ENDED로 전이한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.pauseMeeting()

                note.meetingStatus shouldBe MeetingStatus.PAUSED
                note.isMeetingActive() shouldBe false

                note.endMeeting(Instant.now())

                note.meetingStatus shouldBe MeetingStatus.ENDED
                note.isMeetingActive() shouldBe false
            }

            it("시작 전 회의는 종료할 수 없다") {
                val note = Note.create(PROJECT_ID, "회의")

                shouldThrow<IllegalStateException> { note.endMeeting(Instant.now()) }
                note.meetingStatus shouldBe MeetingStatus.NOT_STARTED
            }

            it("종료된 회의는 중지 콜백을 흡수하고 재시작과 재종료를 거부한다") {
                val note = Note.create(PROJECT_ID, "회의")
                note.startMeetingBy(STARTER_ID)
                note.endMeeting(Instant.now())

                note.pauseMeeting()
                shouldThrow<IllegalStateException> { note.startMeetingBy(STARTER_ID) }
                shouldThrow<IllegalStateException> { note.endMeeting(Instant.now()) }

                note.meetingStatus shouldBe MeetingStatus.ENDED
            }
        }
    })
