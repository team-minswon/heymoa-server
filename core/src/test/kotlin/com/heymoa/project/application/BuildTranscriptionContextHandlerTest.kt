package com.heymoa.project.application

import com.heymoa.note.application.NoteAgendaRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.project.domain.Project
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import com.heymoa.workspace.domain.WorkspaceGuest
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class BuildTranscriptionContextHandlerTest :
    DescribeSpec({
        val notes = mockk<NoteRepository>()
        val projects = mockk<ProjectRepository>()
        val participants = mockk<NoteParticipantRepository>()
        val names = mockk<WorkspaceMemberNameHandler>()
        val guests = mockk<WorkspaceGuestRepository>()
        val agendas = mockk<NoteAgendaRepository>()
        val handler = BuildTranscriptionContextHandler(notes, projects, participants, names, guests, agendas)

        describe("노트가 있으면") {
            it("프로젝트 이름·회의 제목·참석자(워크스페이스 표시 이름)·안건으로 general 을, 참석자 이름으로 terms 를 만든다") {
                every { notes.findById("N") } returns mockk<Note> {
                    every { projectId } returns "P"
                    every { title } returns "주간 회의"
                }
                every { projects.findById("P") } returns mockk<Project> {
                    every { name } returns "결제"
                    every { workspaceId } returns "W"
                }
                every { participants.findAllByNoteId("N") } returns listOf(
                    mockk<NoteParticipant> {
                        every { userId } returns "U"
                        every { guestId } returns null
                    },
                    mockk<NoteParticipant> {
                        every { userId } returns null
                        every { guestId } returns "G"
                    },
                )
                // 계정 이름이 무엇이든 워크스페이스에서 보이는 이름이 맥락에 실린다
                every { names.namesOf("W", listOf("U")) } returns mapOf("U" to "김민수")
                every { guests.findAllByIdIn(listOf("G")) } returns
                    listOf(mockk<WorkspaceGuest> { every { displayName } returns "박동우 멘토님" })
                every { agendas.findAllByNoteId("N") } returns
                    listOf(mockk<NoteAgenda> { every { content } returns "출시 일정" })

                handler.contextOf("N") shouldBe TranscriptionContext(
                    general = listOf(
                        "project" to "결제",
                        "meeting_title" to "주간 회의",
                        "participants" to "김민수, 박동우 멘토님",
                        "agenda" to "출시 일정",
                    ),
                    terms = listOf("김민수", "박동우 멘토님"),
                )
            }
        }

        describe("노트가 없으면") {
            it("빈 맥락을 돌려준다") {
                every { notes.findById("N") } returns null

                handler.contextOf("N") shouldBe TranscriptionContext.EMPTY
            }
        }
    })
