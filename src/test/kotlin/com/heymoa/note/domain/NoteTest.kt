package com.heymoa.note.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class NoteTest :
    DescribeSpec({
        describe("Note를 생성하면") {
            it("제목 공백을 제거하고 프로젝트 ID를 보존한다") {
                val note = Note.create("0HZX2K7M9Q4AB", " 주간 회의 ")

                note.projectId shouldBe "0HZX2K7M9Q4AB"
                note.title shouldBe "주간 회의"
            }

            it("빈 제목과 이백 자 초과 제목을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Note.create("0HZX2K7M9Q4AB", "   ")
                }
                shouldThrow<IllegalArgumentException> {
                    Note.create("0HZX2K7M9Q4AB", "가".repeat(201))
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
                val note = Note.create("0HZX2K7M9Q4AB", "기존")

                note.updateTitle(" 변경 ")

                note.title shouldBe "변경"
            }
        }

        describe("회의를 종료하면") {
            it("IN_PROGRESS에서 ENDED로 전이한다") {
                val note = Note.create("0HZX2K7M9Q4AB", "회의")

                note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
                note.endMeeting()
                note.meetingStatus shouldBe MeetingStatus.ENDED
            }

            it("이미 종료된 회의는 다시 종료할 수 없다") {
                val note = Note.create("0HZX2K7M9Q4AB", "회의")
                note.endMeeting()

                shouldThrow<IllegalArgumentException> { note.endMeeting() }
            }
        }
    })
