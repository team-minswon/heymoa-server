package com.heymoa.note.application

import com.heymoa.note.application.exception.DemoMeetingDateConflictException
import com.heymoa.note.application.exception.DemoMeetingDateInvalidException
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.ProjectView
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class SetDemoMeetingDateServiceTest :
    DescribeSpec({
        val workspaceId = "0HZX2K7M9Q4AB"
        val noteId = "0HZNOTE0001AB"
        val userId = "0HZUSER0001AB"
        val past = Instant.parse("2026-11-02T01:00:00Z")
        val clock = Clock.fixed(Instant.parse("2026-11-12T00:00:00Z"), ZoneOffset.UTC)

        it("기본 설정에서는 원본을 읽거나 저장하지 않는다") {
            val access = mockk<NoteAccessHandler>()
            val notes = mockk<NoteRepository>()
            val service = SetDemoMeetingDateService(
                access,
                mockk(),
                notes,
                DemoMeetingProperties(),
                mockk(),
                clock,
            )
            shouldThrow<WorkspaceNotFoundException> { service(userId, workspaceId, noteId, past) }
            verify(exactly = 0) { access.requireNoteWithProjectForUpdate(any(), any()) }
            verify(exactly = 0) { notes.setBusinessTimeIfNotStarted(any(), any()) }
        }
        it("허용 공간의 관리자만 녹음 전에 지정하고 실제 시각은 건드리지 않는다") {
            val note = Note.create("0HZPROJ0001AB", "회의")
            val project = ProjectView(note.projectId, workspaceId, "프로젝트", 0)
            val access = mockk<NoteAccessHandler>()
            val workspaces = mockk<WorkspaceAccessHandler>()
            val notes = mockk<NoteRepository>()
            val hints = mockk<UserEventHints>(relaxed = true)
            every { access.requireNoteWithProjectForUpdate(userId, noteId) } returns
                NoteAccessHandler.NoteWithProject(note, project)
            every { workspaces.requireAdmin(workspaceId, userId) } returns mockk()
            every { notes.setBusinessTimeIfNotStarted(noteId, past) } returns true
            val service = SetDemoMeetingDateService(
                access,
                workspaces,
                notes,
                DemoMeetingProperties(setOf(workspaceId)),
                hints,
                clock,
            )
            shouldThrow<DemoMeetingDateInvalidException> {
                service(userId, workspaceId, noteId, clock.instant().plusSeconds(1))
            }
            service(userId, workspaceId, noteId, past) shouldBe past
            service(userId, workspaceId, noteId, past) shouldBe past
            note.businessStartedAt shouldBe past
            note.meetingStartedAt shouldBe null
            note.meetingEndedAt shouldBe null
            verify(exactly = 3) { workspaces.requireAdmin(workspaceId, userId) }
            note.startMeetingBy(userId)
            shouldThrow<DemoMeetingDateConflictException> { service(userId, workspaceId, noteId, past) }
            verify(exactly = 2) { notes.setBusinessTimeIfNotStarted(noteId, past) }
        }
        it("세션이나 분석 요청 때문에 조건부 저장이 거절되면 힌트를 내보내지 않는다") {
            val access = mockk<NoteAccessHandler>()
            val workspaces = mockk<WorkspaceAccessHandler>()
            val notes = mockk<NoteRepository>()
            val hints = mockk<UserEventHints>()
            val note = Note.create("0HZPROJ0001AB", "회의")
            every { access.requireNoteWithProjectForUpdate(userId, noteId) } returns
                NoteAccessHandler.NoteWithProject(note, ProjectView(note.projectId, workspaceId, "공간", 0))
            every { workspaces.requireAdmin(workspaceId, userId) } returns mockk()
            every { notes.setBusinessTimeIfNotStarted(noteId, past) } returns false
            val service = SetDemoMeetingDateService(
                access,
                workspaces,
                notes,
                DemoMeetingProperties(setOf(workspaceId)),
                hints,
                clock,
            )
            shouldThrow<DemoMeetingDateConflictException> { service(userId, workspaceId, noteId, past) }
            verify(exactly = 0) { hints.publishAfterCommit(any()) }
        }
        it("공간 멤버라도 관리자가 아니면 날짜를 지정하지 못한다") {
            val access = mockk<NoteAccessHandler>()
            val workspaces = mockk<WorkspaceAccessHandler>()
            val notes = mockk<NoteRepository>()
            val note = Note.create("0HZPROJ0001AB", "회의")
            every { access.requireNoteWithProjectForUpdate(userId, noteId) } returns
                NoteAccessHandler.NoteWithProject(note, ProjectView(note.projectId, workspaceId, "공간", 0))
            every { workspaces.requireAdmin(workspaceId, userId) } throws WorkspaceAccessDeniedException()
            val service = SetDemoMeetingDateService(
                access,
                workspaces,
                notes,
                DemoMeetingProperties(setOf(workspaceId)),
                mockk(),
                clock,
            )
            shouldThrow<WorkspaceAccessDeniedException> { service(userId, workspaceId, noteId, past) }
            verify(exactly = 0) { notes.setBusinessTimeIfNotStarted(any(), any()) }
        }
        it("요청의 공간과 실제 공간이 다르면 저장하지 않는다") {
            val access = mockk<NoteAccessHandler>()
            val notes = mockk<NoteRepository>()
            val note = Note.create("0HZPROJ0001AB", "회의")
            every { access.requireNoteWithProjectForUpdate(userId, noteId) } returns
                NoteAccessHandler.NoteWithProject(note, ProjectView(note.projectId, "0HZX2K7M9Q4AC", "다른 공간", 0))
            val service = SetDemoMeetingDateService(
                access,
                mockk(),
                notes,
                DemoMeetingProperties(setOf(workspaceId)),
                mockk(),
                clock,
            )
            shouldThrow<WorkspaceNotFoundException> { service(userId, workspaceId, noteId, past) }
            verify(exactly = 0) { notes.setBusinessTimeIfNotStarted(any(), any()) }
        }
    })
