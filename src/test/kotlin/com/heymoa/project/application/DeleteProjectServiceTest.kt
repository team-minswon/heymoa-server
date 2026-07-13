package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify

class DeleteProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val service = DeleteProjectService(accessHandler, repository)
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        beforeTest {
            clearMocks(accessHandler, repository)
        }

        describe("프로젝트를 삭제하면") {
            it("ADMIN 접근과 프로젝트 소속을 확인한 뒤 삭제한다") {
                val project = Project.create(workspaceId, "삭제 대상")
                every { accessHandler.requireAdmin(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns project
                every { repository.delete(project) } just Runs

                service(userId, workspaceId, projectId)

                verify(exactly = 1) { accessHandler.requireAdmin(workspaceId, userId) }
                verify(exactly = 1) { repository.delete(project) }
            }

            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { accessHandler.requireAdmin(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    service(userId, workspaceId, projectId)
                }
                verify(exactly = 0) { repository.delete(any()) }
            }
        }
    })
