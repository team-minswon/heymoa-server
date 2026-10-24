package com.heymoa.project.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.project.domain.Project
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class DeleteProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val noteRepository = mockk<NoteRepository>()
        val service =
            DeleteProjectService(
                accessHandler,
                repository,
                noteRepository,
                mockk(relaxed = true),
                mockk(relaxed = true),
                java.time.Clock.systemUTC(),
            )
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        beforeTest {
            clearMocks(accessHandler, repository, noteRepository)
        }

        describe("프로젝트를 삭제하면") {
            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { accessHandler.requireAdmin(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    service(userId, workspaceId, projectId)
                }
                verify(exactly = 0) { repository.delete(any()) }
            }
        }
    })
