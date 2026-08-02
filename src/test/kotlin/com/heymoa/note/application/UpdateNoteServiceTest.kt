package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class UpdateNoteServiceTest :
    DescribeSpec({
        describe("노트 제목을 수정하면") {
            it("락을 획득해 접근을 확인한 뒤 제목을 변경한다") {
                val accessHandler = mockk<NoteAccessHandler>()
                val meetingStarterHandler = mockk<MeetingStarterHandler>()
                val participantHandler = mockk<NoteParticipantHandler>()
                val noteQueryDao = mockk<NoteQueryDao>()
                val service =
                    UpdateNoteService(accessHandler, meetingStarterHandler, participantHandler, noteQueryDao)
                val command = UpdateNoteCommand("0HZX2K7M9Q4AA", "0HZX2K7M9Q4AB", " 변경 ")
                val now = Instant.parse("2026-07-13T00:00:00Z")
                val meetingStartedAt = Instant.parse("2026-07-13T00:01:00Z")
                val note = mockk<Note> {
                    every { id } returns command.noteId
                    every { projectId } returns "0HZX2K7M9Q4AC"
                    every { title } returns "변경"
                    every { createdAt } returns now
                    every { updatedAt } returns now
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                    every { updateTitle(command.title) } just Runs
                }
                every { accessHandler.requireNoteMemberForUpdate(command.userId, command.noteId) } returns note
                every { meetingStarterHandler.resolve(note) } returns null
                every { participantHandler.resolve(command.noteId) } returns listOf(
                    NoteParticipantInfo("0HZX2K7M9Q4AD", "홍길동", "hong@example.com", null),
                )
                every { noteQueryDao.findTimingSnapshotByNoteId(command.noteId) } returns NoteTimingSnapshot(
                    meetingStartedAt,
                    recordedDurationMs = 10_000,
                    activeSessionStartedAt = null,
                )

                val result = service(command)

                result.title shouldBe "변경"
                result.meetingStartedAt shouldBe meetingStartedAt
                result.participants.map { it.name } shouldBe listOf("홍길동")
                verify(exactly = 1) { note.updateTitle(command.title) }
            }
        }
    })
