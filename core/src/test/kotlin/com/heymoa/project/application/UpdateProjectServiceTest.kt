package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk

class UpdateProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val service = UpdateProjectService(accessHandler, repository)
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        beforeTest {
            clearMocks(accessHandler, repository)
            every { accessHandler.requireMember(workspaceId, userId) } returns mockk()
            every { repository.save(any()) } answers { firstArg() }
        }

        describe("프로젝트를 수정하면") {
            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { repository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    service(UpdateProjectCommand(userId, workspaceId, projectId, "변경", null))
                }
            }
        }
    })
