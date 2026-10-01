package com.heymoa.note.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NoteEndBlockTest :
    DescribeSpec({
        fun note(status: MeetingStatus): Note {
            val note = Note.create("0HZX2K7M9Q4AB", "회의")
            when (status) {
                MeetingStatus.NOT_STARTED -> Unit

                MeetingStatus.IN_PROGRESS -> note.startMeetingBy("0HZUSER0001AB")

                MeetingStatus.PAUSED -> {
                    note.startMeetingBy("0HZUSER0001AB")
                    note.pauseMeeting()
                }

                MeetingStatus.ENDED -> {
                    note.startMeetingBy("0HZUSER0001AB")
                    note.endMeeting(Instant.now())
                }
            }
            return note
        }

        describe("종료 가드는") {
            it("이미 끝난 회의를 막고 녹음 여부는 묻지 않는다") {
                note(MeetingStatus.ENDED).endBlock { error("묻지 않아야 한다") } shouldBe EndBlock.ALREADY_ENDED
            }

            it("시작하지 않은 회의를 막고 녹음 여부는 묻지 않는다") {
                note(MeetingStatus.NOT_STARTED).endBlock { error("묻지 않아야 한다") } shouldBe EndBlock.NOT_STARTED
            }

            it("중지한 회의는 녹음 여부를 묻지 않고 통과시킨다") {
                note(MeetingStatus.PAUSED).endBlock { error("묻지 않아야 한다") } shouldBe null
            }

            it("진행 중이고 녹음 중이면 막는다") {
                note(MeetingStatus.IN_PROGRESS).endBlock { true } shouldBe EndBlock.RECORDING
            }

            it("진행 중이고 녹음 중이 아니면 통과시키며 녹음 여부를 한 번만 묻는다") {
                var asked = 0
                note(MeetingStatus.IN_PROGRESS).endBlock {
                    asked++
                    false
                } shouldBe null
                asked shouldBe 1
            }
        }
    })
