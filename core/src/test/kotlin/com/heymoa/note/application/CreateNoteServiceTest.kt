package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.domain.ProjectView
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
                val participantHandler = mockk<NoteParticipantHandler>()
                val repository = mockk<NoteRepository>()
                val participantRepository = mockk<NoteParticipantRepository>()
                val service =
                    CreateNoteService(
                        accessHandler,
                        participantHandler,
                        repository,
                        participantRepository,
                        mockk(relaxed = true),
                    )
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
                    every { meetingStartedAt } returns null
                    every { displayStartedAt } returns null
                    every { displayEndedAt } returns null
                    every { meetingEndedAt } returns null
                    every { contextTopic } returns null
                    every { contextBackground } returns null
                }
                val project =
                    ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = "0HZX2K7M9Q4AW", name = "출시", approvalVersion = 0)
                every { accessHandler.requireProjectMemberForNoteCreation(command.userId, command.projectId) } returns
                    project
                every { repository.save(capture(noteSlot)) } returns saved
                val participantSlot = slot<List<NoteParticipant>>()
                every { participantRepository.saveAll(capture(participantSlot)) } returns emptyList()
                every { participantHandler.resolve("0HZX2K7M9Q4AC") } returns listOf(
                    NoteParticipantInfo(
                        participantId = "0HZX2K7M9Q4AP",
                        userId = command.userId,
                        guestId = null,
                        name = "홍길동",
                        email = "hong@example.com",
                        image = null,
                    ),
                )

                val result = service(command)

                noteSlot.captured.projectId shouldBe command.projectId
                noteSlot.captured.title shouldBe "회의"
                // 만든 사람이 참여자로 함께 저장된다.
                participantSlot.captured.map { it.userId } shouldBe listOf(command.userId)
                result.participants.map { it.userId } shouldBe listOf(command.userId)
                // 접근 검증이 읽은 프로젝트에서 그대로 나온다. 이 둘 때문에 화면이 조회를 한 번 더 사지 않는다.
                result.workspaceId shouldBe "0HZX2K7M9Q4AW"
                result.projectName shouldBe "출시"
            }
        }
    })
