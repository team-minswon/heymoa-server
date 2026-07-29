package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.time.Instant

class CreateNoteServiceTest :
    DescribeSpec({
        describe("노트를 생성하면") {
            it("프로젝트 멤버 접근을 확인하고 정규화한 노트를 저장한다") {
                val accessHandler = mockk<NoteAccessHandler>()
                val repository = mockk<NoteRepository>()
                val service = CreateNoteService(accessHandler, repository)
                val command = CreateNoteCommand("0HZX2K7M9Q4AA", "0HZX2K7M9Q4AB", " 회의 ")
                val noteSlot = slot<Note>()
                val now = Instant.parse("2026-07-13T00:00:00Z")
                val saved = mockk<Note> {
                    every { id } returns "0HZX2K7M9Q4AC"
                    every { projectId } returns command.projectId
                    every { title } returns "회의"
                    every { createdAt } returns now
                    every { updatedAt } returns now
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                }
                every { accessHandler.requireProjectMember(command.userId, command.projectId) } returns mockk()
                every { repository.save(capture(noteSlot)) } returns saved

                val result = service(command)

                result.title shouldBe "회의"
                result.meetingStartedAt shouldBe null
                result.recordedDurationMs shouldBe 0
                result.activeSessionStartedAt shouldBe null
                noteSlot.captured.projectId shouldBe command.projectId
                noteSlot.captured.title shouldBe "회의"
            }
        }
    })
