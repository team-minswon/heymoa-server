package com.heymoa.note.application

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.ProjectView
import com.heymoa.shared.infra.DiarizationProperties
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val NOTE_ID = "0HZX2K7M9Q4AB"

private fun service(accessHandler: NoteAccessHandler, noteRepository: NoteRepository) = DeleteNoteService(
    accessHandler,
    noteRepository,
    listOf(NoteDeletionCleanup { _, _, _ -> }),
    listOf(NoteDeletionContributor { emptyList() }),
    mockk(relaxed = true),
    mockk<DiarizationProperties> { every { leaseDuration } returns Duration.ofMinutes(15) },
    Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneOffset.UTC),
    mockk(relaxed = true),
)

class DeleteNoteServiceTest :
    DescribeSpec({
        describe("노트를 삭제하면") {
            MeetingStatus.entries.forEach { status ->
                it("$status 노트는 락을 획득해 지운다") {
                    val accessHandler = mockk<NoteAccessHandler>()
                    val noteRepository = mockk<NoteRepository>()
                    val service = service(accessHandler, noteRepository)
                    val note = mockk<Note> {
                        every { meetingStatus } returns status
                        every { projectId } returns
                            "project"
                    }
                    every { accessHandler.requireNoteMemberForDeletion(USER_ID, NOTE_ID) } returns note
                    every { accessHandler.requireProjectMember(USER_ID, "project") } returns
                        ProjectView("project", "ws", "프로젝트", 1)
                    every { noteRepository.delete(note) } just runs

                    service(USER_ID, NOTE_ID)

                    verify(exactly = 1) { accessHandler.requireNoteMemberForDeletion(USER_ID, NOTE_ID) }
                    verify(exactly = 1) { noteRepository.delete(note) }
                }
            }
        }
    })
