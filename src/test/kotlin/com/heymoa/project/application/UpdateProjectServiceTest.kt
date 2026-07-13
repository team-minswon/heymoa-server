package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class UpdateProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val service = UpdateProjectService(accessHandler, repository)
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        describe("프로젝트를 수정하면") {
            it("멤버 접근과 프로젝트 소속을 확인한 뒤 정보를 변경한다") {
                val now = Instant.parse("2026-07-13T00:00:00Z")
                val project = mockk<Project>()
                every { project.id } returns projectId
                every { project.workspaceId } returns workspaceId
                every { project.name } returns "변경"
                every { project.description } returns null
                every { project.createdAt } returns now
                every { project.updatedAt } returns now
                every { project.update(" 변경 ", null) } just Runs
                every { accessHandler.requireMember(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns project

                val result = service(UpdateProjectCommand(userId, workspaceId, projectId, " 변경 ", null))

                result.name shouldBe "변경"
                verify(exactly = 1) { project.update(" 변경 ", null) }
                verify(exactly = 1) { accessHandler.requireMember(workspaceId, userId) }
            }

            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { accessHandler.requireMember(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    service(UpdateProjectCommand(userId, workspaceId, projectId, "변경", null))
                }
            }
        }
    })
