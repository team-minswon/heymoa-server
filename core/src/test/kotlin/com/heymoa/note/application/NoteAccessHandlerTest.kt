package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.ProjectView
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class NoteAccessHandlerTest :
    DescribeSpec({
        val noteRepository = mockk<NoteRepository>()
        val projectReader = mockk<ProjectReader>()
        val memberRepository = mockk<WorkspaceMemberRepository>()
        val handler = NoteAccessHandler(noteRepository, projectReader, memberRepository)
        val userId = "0HZX2K7M9Q4AA"
        val projectId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AD"

        describe("프로젝트 접근을 확인하면") {
            it("워크스페이스 멤버에게 프로젝트를 반환한다") {
                val project =
                    ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = workspaceId, name = "프로젝트", approvalVersion = 0)
                every { projectReader.findById(projectId) } returns project
                every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns mockk()

                handler.requireProjectMember(userId, projectId) shouldBe project
            }

            it("프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { projectReader.findById(projectId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    handler.requireProjectMember(userId, projectId)
                }
            }

            it("워크스페이스 멤버가 아니면 존재를 숨긴다") {
                val project =
                    ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = workspaceId, name = "프로젝트", approvalVersion = 0)
                every { projectReader.findById(projectId) } returns project
                every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns null

                shouldThrow<WorkspaceNotFoundException> {
                    handler.requireProjectMember(userId, projectId)
                }
            }
        }

        describe("노트 접근을 확인하면") {
            it("노트가 없으면 찾을 수 없음으로 처리한다") {
                every { noteRepository.findById(noteId) } returns null

                shouldThrow<NoteNotFoundException> {
                    handler.requireNoteMember(userId, noteId)
                }
            }

            it("검증이 읽은 프로젝트를 노트와 함께 돌려준다") {
                // 이것이 없던 동안 화면은 워크스페이스를 알려고 프로젝트를 한 번 더 조회했다.
                val note = mockk<Note> { every { this@mockk.projectId } returns projectId }
                val project =
                    ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = workspaceId, name = "프로젝트", approvalVersion = 0)
                every { noteRepository.findById(noteId) } returns note
                every { projectReader.findById(projectId) } returns project
                every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns mockk()

                handler.requireNoteWithProject(userId, noteId) shouldBe
                    NoteAccessHandler.NoteWithProject(note, project)
            }

            it("수정 접근은 비관적 락으로 노트를 조회한다") {
                val note = mockk<Note> { every { this@mockk.projectId } returns projectId }
                val project =
                    ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = workspaceId, name = "프로젝트", approvalVersion = 0)
                every { noteRepository.findByIdForUpdate(noteId) } returns note
                every { projectReader.findById(projectId) } returns project
                // 멤버 행을 FOR SHARE 로 읽는다 — 탈퇴·워크스페이스 삭제의 멤버 삭제가 이 쓰기 뒤에 줄 선다(PRO-69)
                every { memberRepository.findByWorkspaceIdAndUserIdForShare(workspaceId, userId) } returns mockk()

                handler.requireNoteMemberForUpdate(userId, noteId) shouldBe note
            }
        }
    })
