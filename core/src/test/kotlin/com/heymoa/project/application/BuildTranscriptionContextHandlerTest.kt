package com.heymoa.project.application

import com.heymoa.note.application.NoteAgendaRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTerm
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import com.heymoa.workspace.application.WorkspaceTermRepository
import com.heymoa.workspace.domain.WorkspaceGuest
import com.heymoa.workspace.domain.WorkspaceTerm
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class BuildTranscriptionContextHandlerTest :
    DescribeSpec({
        val notes = mockk<NoteRepository>()
        val projects = mockk<ProjectRepository>()
        val participants = mockk<NoteParticipantRepository>()
        val names = mockk<WorkspaceMemberNameHandler>()
        val guests = mockk<WorkspaceGuestRepository>()
        val agendas = mockk<NoteAgendaRepository>()
        val projectTerms = mockk<ProjectTermRepository>()
        val workspaceTerms = mockk<WorkspaceTermRepository>()
        val handler = BuildTranscriptionContextHandler(
            notes,
            projects,
            participants,
            names,
            guests,
            agendas,
            projectTerms,
            workspaceTerms,
        )

        beforeTest {
            every { projectTerms.findAllByProjectId(any()) } returns emptyList()
            every { workspaceTerms.findAllByWorkspaceId(any()) } returns emptyList()
        }

        describe("노트가 있으면") {
            it("프로젝트 이름·회의 제목·참석자(워크스페이스 표시 이름)·안건으로 general 을, 참석자 이름으로 terms 를 만든다") {
                every { notes.findById("N") } returns mockk<Note> {
                    every { projectId } returns "P"
                    every { title } returns "주간 회의"
                    every { contextTopic } returns null
                    every { contextBackground } returns null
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

        describe("용어 사전이 있으면") {
            fun noteWithProject() {
                every { notes.findById("N") } returns mockk<Note> {
                    every { projectId } returns "P"
                    every { title } returns "주간 회의"
                    every { contextTopic } returns null
                    every { contextBackground } returns null
                }
                every { projects.findById("P") } returns mockk<Project> {
                    every { name } returns "결제"
                    every { workspaceId } returns "W"
                }
                every { participants.findAllByNoteId("N") } returns emptyList()
                every { names.namesOf("W", emptyList()) } returns emptyMap()
                every { guests.findAllByIdIn(emptyList()) } returns emptyList()
                every { agendas.findAllByNoteId("N") } returns emptyList()
            }

            it("프로젝트 용어 → 워크스페이스 용어 순으로 싣고 대소문자만 다른 중복은 앞의 것만 남긴다") {
                noteWithProject()
                every { projectTerms.findAllByProjectId("P") } returns
                    listOf("Kafka", "결제 게이트웨이").map { ProjectTerm.restore("T", "P", it, Instant.EPOCH) }
                every { workspaceTerms.findAllByWorkspaceId("W") } returns
                    listOf("KAFKA", "HeyMoa").map { WorkspaceTerm.restore("T", "W", it, Instant.EPOCH) }

                handler.contextOf("N").terms shouldBe listOf("Kafka", "결제 게이트웨이", "HeyMoa")
            }

            it("글자 합계 상한을 넘으면 뒤(워크스페이스 용어)부터 잘린다") {
                noteWithProject()
                val big = "가".repeat(40)
                every { projectTerms.findAllByProjectId("P") } returns
                    (1..100).map { ProjectTerm.restore("T", "P", "$it$big".take(40), Instant.EPOCH) }
                every { workspaceTerms.findAllByWorkspaceId("W") } returns
                    (1..200).map { WorkspaceTerm.restore("T", "W", "w$it$big".take(40), Instant.EPOCH) }

                val terms = handler.contextOf("N").terms

                terms.sumOf { it.length } shouldBe 5_000
                terms.take(100).all { it.first().isDigit() } shouldBe true
            }
        }

        describe("사용자가 회의 맥락을 적었으면") {
            it("주제는 general 의 topic 으로, 배경은 text 로 싣는다") {
                every { notes.findById("N") } returns mockk<Note> {
                    every { projectId } returns "P"
                    every { title } returns "주간 회의"
                    every { contextTopic } returns "분기 로드맵"
                    every { contextBackground } returns "3분기 일정을 정한다"
                }
                every { projects.findById("P") } returns mockk<Project> {
                    every { name } returns "결제"
                    every { workspaceId } returns "W"
                }
                every { participants.findAllByNoteId("N") } returns emptyList()
                every { names.namesOf("W", emptyList()) } returns emptyMap()
                every { guests.findAllByIdIn(emptyList()) } returns emptyList()
                every { agendas.findAllByNoteId("N") } returns emptyList()

                handler.contextOf("N") shouldBe TranscriptionContext(
                    general = listOf("project" to "결제", "meeting_title" to "주간 회의", "topic" to "분기 로드맵"),
                    text = "3분기 일정을 정한다",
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
