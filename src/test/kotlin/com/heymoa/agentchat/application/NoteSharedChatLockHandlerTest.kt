package com.heymoa.agentchat.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.Project
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class NoteSharedChatLockHandlerTest :
    DescribeSpec({
        val noteAccessHandler = mockk<NoteAccessHandler>()
        val noteSharedChatRepository = mockk<NoteSharedChatRepository>()
        val projectRepository = mockk<ProjectRepository>()
        val handler = NoteSharedChatLockHandler(noteAccessHandler, noteSharedChatRepository, projectRepository)

        val noteId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AD"
        val chatId = "0HZX2K7M9Q4AE"
        val userId = "0HZX2K7M9Q4AF"

        beforeEach { clearMocks(noteAccessHandler, noteSharedChatRepository, projectRepository) }

        describe("공유 챗을 확보할 때") {
            it("챗이 없으면 프로젝트의 워크스페이스로 새로 만들어 저장한다") {
                val note = mockk<Note> {
                    every { id } returns noteId
                    every { this@mockk.projectId } returns projectId
                }
                every { noteSharedChatRepository.findByNoteIdForUpdate(noteId) } returns null
                every { projectRepository.findById(projectId) } returns Project.create(workspaceId, "프로젝트")
                every { noteSharedChatRepository.save(any()) } answers { firstArg() }

                val chat = handler.findOrCreate(note)

                chat.noteId shouldBe noteId
                chat.workspaceId shouldBe workspaceId
                verify(exactly = 1) { noteSharedChatRepository.save(any()) }
            }

            it("프로젝트가 없으면 ProjectNotFoundException을 던진다") {
                val note = mockk<Note> {
                    every { id } returns noteId
                    every { this@mockk.projectId } returns projectId
                }
                every { noteSharedChatRepository.findByNoteIdForUpdate(noteId) } returns null
                every { projectRepository.findById(projectId) } returns null

                shouldThrow<ProjectNotFoundException> { handler.findOrCreate(note) }

                verify(exactly = 0) { noteSharedChatRepository.save(any()) }
            }
        }

        describe("잠금 대상 챗이 없으면") {
            it("해제는 조용히 반환한다") {
                every { noteSharedChatRepository.findByIdForUpdate(chatId) } returns null

                handler.release(chatId, userId, Instant.now())
            }

            it("갱신은 null을 돌려준다") {
                every { noteSharedChatRepository.findByIdForUpdate(chatId) } returns null

                handler.renew(chatId, userId, Instant.now()).shouldBeNull()
            }
        }
    })
