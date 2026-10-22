package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.UpdateNoteContextCommand
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.ProjectView
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class UpdateNoteContextServiceTest :
    DescribeSpec({
        val access = mockk<NoteAccessHandler>()
        val patch = mockk<PatchNoteHandler>()
        val notes = mockk<NoteRepository>()
        val service = UpdateNoteContextService(access, patch, notes, mockk(relaxed = true))
        val project = mockk<ProjectView>(relaxed = true)
        val command = UpdateNoteContextCommand("U", "N", " 분기 로드맵 ", " 배경 ")

        beforeTest { clearMocks(access, patch, notes) }

        describe("회의 맥락을 바꾸면") {
            it("진행 중인 회의는 정규화해 저장하고 응답을 조립한다") {
                val note = Note.create("P", "회의").apply { startMeetingBy("U") }
                val saved = Note.restore(
                    "N", "P", "회의", note.meetingStatus, null, null, "U", null, false, "분기 로드맵", "배경",
                    Instant.EPOCH, Instant.EPOCH,
                )
                val result = mockk<NoteResult>()
                every { access.requireNoteWithProjectForUpdate("U", "N") } returns
                    NoteAccessHandler.NoteWithProject(note, project)
                every { notes.save(note) } returns saved
                every { patch.saveAndResult(saved, project) } returns result

                service(command) shouldBe result
                note.contextTopic shouldBe "분기 로드맵"
                note.contextBackground shouldBe "배경"
            }

            it("종료된 회의는 거절하고 저장하지 않는다") {
                val note = Note.create("P", "회의").apply {
                    startMeetingBy("U")
                    endMeeting(Instant.now())
                }
                every { access.requireNoteWithProjectForUpdate("U", "N") } returns
                    NoteAccessHandler.NoteWithProject(note, project)

                shouldThrow<MeetingAlreadyEndedException> { service(command) }
                verify(exactly = 0) { notes.save(any()) }
                note.contextTopic shouldBe null
            }
        }
    })
